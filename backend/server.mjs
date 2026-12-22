import { comparisonServer } from './http.mjs'
import { createAnalyzer, models } from './gemini.mjs'

const key = process.env.GEMINI_API_KEY?.trim()
if (!key || key === 'ADD API KEY') {
  console.error('Set GEMINI_API_KEY in backend/.env and restart the server.')
  process.exit(1)
}
// Optional single-model runs for side-by-side testing, with no automatic fallback.
const only = process.env.GEMINI_MODEL
if (only && !models.includes(only)) throw new Error('Unsupported GEMINI_MODEL')
const analyze = createAnalyzer(key, fetch, only ? [only] : models)
const server = comparisonServer(analyze)
server.listen(8787, '127.0.0.1', () => console.log('Planogram backend ready at http://127.0.0.1:8787'))
