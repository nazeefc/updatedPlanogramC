import test from 'node:test'
import assert from 'node:assert/strict'
import { createAnalyzer, models } from './gemini.mjs'
import { comparisonServer } from './http.mjs'
import { once } from 'node:events'

const input = { catalogue: [{ id: '390365', name: 'Milk 185ml' }], image: '/9j/AA==' }
const item = { id: '390365', shelf: 1, position: 2, facings: 3 }
const plan = { items: [item] }

test('loopback HTTP contract including browser isolation and the health route', async t => {
  const server = comparisonServer(createAnalyzer('fake', async () => reply(plan)))
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(() => server.close())
  const base = 'http://127.0.0.1:' + server.address().port
  const health = await fetch(base + '/health')
  assert.deepEqual(await health.json(), { ready: true })
  const options = { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(input) }
  const response = await fetch(base + '/plan', options)
  assert.deepEqual((await response.json()).items, plan.items)
  options.headers.Origin = 'https://example.org'
  assert.equal((await fetch(base + '/plan', options)).status, 403)
})

const reply = data => Response.json({ candidates: [{ finishReason: 'STOP',
    content: { parts: [{ text: JSON.stringify(data) }] } }] })

test('one quota fallback, then exact-input cache, changed image misses cache', async () => {
  const calls = []
  const analyze = createAnalyzer('fake', async (url, options) => {
    assert.equal(options.headers['x-goog-api-key'], 'fake')
    assert.equal(options.body.includes('fake'), false)
    calls.push(url)
    return calls.length === 1 ? new Response('', { status: 429 }) : reply(plan)
  })
  const result = await analyze('plan', input)
  assert.ok(calls[0].includes(models[0]))
  assert.ok(calls[1].includes(models[1]))
  assert.equal(result.model, models[1])
  assert.equal((await analyze('plan', input)).cached, true)
  assert.equal((await analyze('plan', { ...input, image: '/9j/BB==' })).cached, false)
  assert.equal(calls.length, 3)
})

test('503 retries the same model once, then falls back with increasing delays', async () => {
  for (const busyCount of [1, 2, 3, 4]) {
    const calls = []
    const delays = []
    const analyze = createAnalyzer('fake', async url => {
      calls.push(models.find(m => url.includes(m)))
      return calls.length <= busyCount ? new Response('busy', { status: 503 }) : reply(plan)
    }, models, async ms => delays.push(ms))
    if (busyCount === 4) {
      await assert.rejects(analyze('plan', input), { status: 503, message: /temporarily busy/ })
    } else {
      const result = await analyze('plan', input)
      assert.equal(result.model, models[busyCount === 1 ? 0 : 1])
      assert.equal((await analyze('plan', input)).cached, true)
    }
    assert.deepEqual(calls, [models[0], models[0], models[1], models[1]].slice(0, busyCount + 1))
    assert.equal(delays.length, calls.length - 1)
    delays.forEach((ms, i) => assert.ok(ms >= 1000 * 2 ** i && ms < 1000 * 2 ** i + 400))
  }
})

test('honors Retry-After and keeps fixed-model mode on the selected model', async () => {
  let calls = 0
  const analyze = createAnalyzer('fake', async url => {
    assert.ok(url.includes(models[1]))
    calls++
    return new Response('', { status: 503, headers: { 'Retry-After': '5' } })
  }, [models[1]], async ms => assert.equal(ms, 5000))
  await assert.rejects(analyze('plan', input), { status: 503 })
  assert.equal(calls, 2)
})

test('primary timeout leaves the backup a live request signal', async () => {
  const calls = []
  const controller = new AbortController()
  const analyze = createAnalyzer('fake', async (url, options) => {
    calls.push(url)
    if (calls.length === 1) {
      assert.notEqual(options.signal, controller.signal)
      throw new DOMException('slow upstream', 'TimeoutError')
    }
    assert.equal(options.signal, controller.signal)
    assert.equal(options.signal.aborted, false)
    return reply(plan)
  })
  assert.equal((await analyze('plan', input, controller.signal)).model, models[1])
  assert.equal(calls.length, 2)
})

test('cancellation during backoff stops further Gemini calls', async () => {
  const controller = new AbortController()
  let calls = 0
  const analyze = createAnalyzer('fake', async () => {
    calls++
    controller.abort()
    return new Response('', { status: 503 })
  })
  await assert.rejects(analyze('plan', input, controller.signal), { name: 'AbortError' })
  assert.equal(calls, 1)
})

test('quota exhaustion and bad keys never produce scores', async () => {
  for (const status of [429, 403]) {
    let calls = 0
    const analyze = createAnalyzer('fake', async () => {
      calls++
      return new Response('', { status })
    })
    await assert.rejects(analyze('plan', input), { status })
    assert.equal(calls, status === 429 ? 2 : 1)
  }
})

test('bad ids and incomplete responses retried only once', async () => {
  for (const items of [[], [item, item], [{ ...item, id: 'unknown' }]]) {
    let calls = 0
    const analyze = createAnalyzer('fake', async () => { calls++; return reply({ items }) })
    await assert.rejects(analyze('plan', input), { status: 502 })
    assert.equal(calls, 2)
  }
})

test('actual photo, reference and crop sent as distinct images and invalid box rejected', async () => {
  const check = { ...input, targets: [{ ...item, reference: input.image, crop: input.image }] }
  const row = { ...item, identity: 'EXACT', visible: 'Milk', reason: 'Readable', box: [0, 0, 30, 1010] }
  let calls = 0
  const analyze = createAnalyzer('fake', async (_, options) => {
    const parts = JSON.parse(options.body).contents[0].parts
    assert.equal(parts.filter(p => p.inlineData).length, 3)
    calls++
    if (calls === 2) row.box[3] = 300
    return reply({ items: [row], extras: [row] })
  })
  const result = await analyze('check', check)
  assert.equal(calls, 2)
  assert.deepEqual(result.extras, [])
  assert.deepEqual(result.items[0].box, [0, 0, 30, 300])
})

test('rejects URL inputs and unknown tasks before API call', async () => {
  const analyze = createAnalyzer('fake', () => assert.fail('unexpected API call'))
  await assert.rejects(analyze('plan', { ...input, image: 'http://example.org' }), { status: 400 })
  await assert.rejects(analyze('prompt', input), { status: 400 })
})

test('supports x-goog-api-key header for AQ keys', async () => {
  const analyze = createAnalyzer('AQ.testtoken123456789012345678901234567890', async (_, options) => {
    assert.equal(options.headers['x-goog-api-key'], 'AQ.testtoken123456789012345678901234567890')
    assert.equal(options.headers['Authorization'], undefined)
    return reply(plan)
  })
  const result = await analyze('plan', input)
  assert.equal(result.items.length, 1)
})

