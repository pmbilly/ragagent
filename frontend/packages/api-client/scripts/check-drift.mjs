#!/usr/bin/env node
/** 重生成 schema.d.ts 并与工作区比对（drift 即非 0 退出）。 */
import { execSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
execSync('node scripts/generate.mjs', { cwd: resolve(here, '..'), stdio: 'inherit' })
try {
  execSync('git diff --exit-code -- src/schema.d.ts', { cwd: resolve(here, '..'), stdio: 'inherit' })
  console.log('✓ schema.d.ts 与 OpenAPI 导出一致（无漂移）')
} catch {
  console.error('✗ schema.d.ts 与 OpenAPI 导出漂移——后端契约变了，跑 npm run gen:api 重新生成并同提交')
  process.exit(1)
}
