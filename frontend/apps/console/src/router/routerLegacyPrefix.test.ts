import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readSource } from '../testSupport/sourcePaths.ts'

const router = readSource('router/index.ts')

test('旧前缀 /platform 一次性重定向到 /console，保留子路径', () => {
  assert.match(router, /path: "\/platform\/:pathMatch\(\.\*\)\*"/)
  assert.match(router, /to\.path\.slice\("\/platform"\.length\)/)
  assert.match(router, /`\/console\$\{rest\}`/)
})

test('Lite 存量路径值 /platform 迁移为 /console', () => {
  assert.match(router, /saved === "\/platform" \|\| saved\?\.startsWith\("\/platform\/"\)/)
  assert.match(router, /saved = `\/console\$\{saved\.slice\("\/platform"\.length\)\}`/)
  assert.match(router, /sessionStorage\.setItem\(LITE_LAST_PATH_KEY, saved\)/)
})