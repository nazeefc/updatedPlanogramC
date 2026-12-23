import { createHash } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'
import { Failure, prepare } from './analysis.mjs'

export const models = ['gemini-3.6-flash', 'gemini-3.5-flash-lite']

const transient = new Set([500, 502, 503, 504])

function retryDelay(response, failures) {
  const hint = response.headers.get('retry-after')
  const until = hint && /^\d+$/.test(hint) ? Number(hint) * 1000 : Date.parse(hint) - Date.now()
  const backoff = 1000 * 2 ** failures + Math.floor(Math.random() * 400)
  return Math.max(backoff, Number.isFinite(until) ? until : 0)
}

// Store only validated observations in memory, keyed by the exact input including JPEG bytes.
export function createAnalyzer(key, send = fetch, order = models, wait = sleep) {
  const cache = new Map()
  return async function analyze(task, input, signal) {
    const { request, validate } = prepare(task, input)
    const body = JSON.stringify(request)
    const hash = createHash('sha256').update(body).digest('hex')
    const hit = cache.get(hash)
    if (hit && hit.expires > Date.now()) return { ...hit.value, cached: true }
    let failures = 0
    modelLoop: for (const model of order) {
      const hasBackup = model !== order.at(-1)
      // Reserve time for 3.6 within the server's 115 s deadline, even if 3.8 hangs.
      const deadline = hasBackup ? AbortSignal.timeout(40_000) : null
      const active = deadline && signal ? AbortSignal.any([signal, deadline]) : deadline ?? signal
      for (let attempt = 0; attempt < 2; attempt++) {
        signal?.throwIfAborted()
        if (deadline?.aborted) continue modelLoop
        let response, payload
        try {
          const headers = {
            'Content-Type': 'application/json',
            'x-goog-api-key': key
          }
          response = await send(
            'https://generativelanguage.googleapis.com/v1beta/models/' + model + ':generateContent',
            { method: 'POST', redirect: 'error', signal: active, headers, body }
          )
          payload = await response.json().catch(() => null)
          signal?.throwIfAborted()
          if (deadline?.aborted) continue modelLoop
        } catch (error) {
          signal?.throwIfAborted()
          if (hasBackup && (deadline.aborted || error.name === 'TimeoutError')) continue modelLoop
          throw error
        }
        if (response.status === 429 && hasBackup) continue modelLoop
        if (response.status === 429) throw new Failure(429, 'Gemini quota reached. Check AI Studio limits and retry later.')
        if (transient.has(response.status)) {
          // Bound retries within the HTTP deadline. Never retry a busy model before Retry-After.
          const delay = retryDelay(response, failures++)
          const retrySame = attempt === 0 && delay <= 15_000
          if (!retrySame && !hasBackup) {
            throw new Failure(503, 'Gemini is temporarily busy (HTTP ' + response.status +
              '). Wait a minute and tap Retry. No score was calculated.')
          }
          await wait(Math.min(delay, 15_000), undefined, { signal })
          if (retrySame) continue
          continue modelLoop
        }
        if (!response.ok) {
          console.error('Gemini API error response:', response.status, JSON.stringify(payload))
          if ([401, 403].includes(response.status) || payload?.error?.details?.some(d => d.reason === 'API_KEY_INVALID'))
            throw new Failure(403, 'Check GEMINI_API_KEY and Gemini API permissions on the PC.')
          if (response.status === 404) throw new Failure(404, model + ' is unavailable for this project. Check AI Studio model access.')
          throw new Failure(502, 'Gemini request failed (HTTP ' + response.status + '). Check model access and try again.')
        }
        const candidate = payload?.candidates?.[0]
        if (candidate?.finishReason !== 'STOP')
          throw new Failure(502, 'Gemini returned no complete analysis. Check photo quality and retry.')
        let result
        try {
          result = JSON.parse(candidate.content.parts.filter(p => !p.thought).map(p => p.text).join(''))
        } catch { continue }
        if (!validate(result)) continue
        const value = { items: result.items, extras: result.extras ?? [], model, cached: false }
        if (cache.size >= 128) cache.delete(cache.keys().next().value)
        cache.set(hash, { value, expires: Date.now() + 30 * 60_000 })
        return value
      }
      break
    }
    throw new Failure(502, 'Incomplete or invalid AI results. No score was calculated. Retry.')
  }
}
