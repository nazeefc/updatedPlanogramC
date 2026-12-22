import { createServer } from 'node:http'
import { Failure } from './analysis.mjs'

export function comparisonServer(analyze) {
  let active = 0
  const limit = 14 * 1024 * 1024
  return createServer(async (req, res) => {
    function reply(status, data) {
      if (res.destroyed) return
      res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
      res.end(JSON.stringify(data))
    }
    if (req.headers.origin || ![`127.0.0.1:${req.socket.localPort}`, `localhost:${req.socket.localPort}`].includes(req.headers.host))
      return reply(403, { error: 'Local clients only.' })
    if (req.method === 'GET' && req.url === '/health') return reply(200, { ready: true })
    if (req.method !== 'POST' || !['/plan', '/check'].includes(req.url) ||
        req.headers['content-type']?.split(';')[0] !== 'application/json')
      return reply(400, { error: 'Invalid comparison route.' })
    if (active >= 2) return reply(503, { error: 'Comparison busy. Retry shortly.' })
    active++
    const controller = new AbortController()
    res.on('close', () => controller.abort())
    const timeout = setTimeout(() => controller.abort(), 115_000)
    try {
      const chunks = []
      let bytes = 0
      for await (const chunk of req.iterator({ destroyOnReturn: false })) {
        bytes += chunk.length
        if (bytes > limit) throw new Failure(413, 'Image upload too large.')
        chunks.push(chunk)
      }
      const input = JSON.parse(Buffer.concat(chunks).toString('utf8'))
      reply(200, await analyze(req.url.slice(1), input, controller.signal))
    } catch (error) {
      if (error instanceof Failure) reply(error.status, { error: error.message })
      else if (error instanceof SyntaxError) reply(400, { error: 'Invalid JSON.' })
      else if (controller.signal.aborted) reply(504, { error: 'Gemini timed out. Retry.' })
      else reply(502, { error: 'Cannot reach Gemini. Check the PC internet connection.' })
    } finally {
      active--
      clearTimeout(timeout)
    }
  })
}
