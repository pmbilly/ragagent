import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const source = readFileSync(join(here, 'AgentStreamDisplay.vue'), 'utf8')

// 实锤：complete 事件先于消息落库（服务端 finalizer 稍后才写 content），
// 最终水合若只跑一次，会在 403 后停在占位状态，直到手动刷新。
test('final media hydration retries across the server-side persist window', () => {
  const block = source.slice(
    source.indexOf('const FINAL_MEDIA_RETRY_DELAYS_MS'),
    source.indexOf('// Whether any currently visible step'),
  )

  assert.match(block, /\[0, 700, 2000, 4000\]/)
  assert.match(block, /clearProtectedFileFailureCache\(\)/)
  assert.match(block, /hydrateProtectedFileImages\(root, protectedFileAccess\.value\)/)
  assert.match(block, /hasPendingProtectedMedia\(root\)/)
  assert.match(block, /img\[data-protected-src\]\[data-auth-hydrated="0"\]/)
})