// 契约类型漂移检查：重新生成到临时文件，与入库的 schema.d.ts 逐字比较。
// 不要求本机启动后端——输入固定是后端测试资源里的入库快照。
// 用法：node scripts/check-api.mjs [--update]   （--update 用于接受有意变更后重新落盘）
import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const snapshot = resolve(frontendRoot, '../backend/app/src/test/resources/contracts/openapi-snapshot.json')
const committed = resolve(frontendRoot, 'packages/api-client/src/schema.d.ts')

const bin = resolve(frontendRoot, 'node_modules/.bin/openapi-typescript')
const tmp = mkdtempSync(join(tmpdir(), 'api-schema-'))
const generated = join(tmp, 'schema.d.ts')
try {
  execFileSync(bin, [snapshot, '-o', generated], { stdio: 'inherit' })
  const a = readFileSync(committed)
  const b = readFileSync(generated)
  if (!a.equals(b)) {
    if (process.argv.includes('--update')) {
      writeFileSync(committed, b)
      console.error('✓ schema.d.ts 已按当前快照更新（确认 OpenAPI 变更为有意后再跑）')
      process.exit(0)
    }
    console.error('✗ 生成类型与入库快照漂移：packages/api-client/src/schema.d.ts 与快照不一致。')
    console.error('  确认变更为有意后运行 `npm run gen:api` 重新落盘；禁止手改生成文件。')
    process.exit(1)
  }
  console.log('✓ 契约类型与入库快照一致（逐字比较通过）')
} finally {
  rmSync(tmp, { recursive: true, force: true })
}
