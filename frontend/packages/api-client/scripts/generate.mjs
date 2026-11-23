#!/usr/bin/env node
/**
 * 从 backend/app/target/openapi.json 生成 src/schema.d.ts。
 *
 * 输入：OPENAPI_FILE（默认 <repo>/backend/app/target/openapi.json，由
 * backend 的 OpenApiExportTest 产出）。先跑后端导出再跑本脚本。
 */
import openapiTS, { astToString } from 'openapi-typescript'
import { writeFileSync, readFileSync, existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const repoRoot = resolve(here, '../../../..')
const inputPath = process.env.OPENAPI_FILE ?? resolve(repoRoot, 'backend/app/target/openapi.json')
const outPath = resolve(here, '../src/schema.d.ts')

if (!existsSync(inputPath)) {
  console.error(`✗ OpenAPI 输入不存在：${inputPath}\n  先跑后端导出：mvn -pl backend/app test -Dtest=OpenApiExportTest`)
  process.exit(1)
}

// 打印实际安装的版本，版本漂移立刻失败（不要 try/catch 吞掉）
const pkg = JSON.parse(readFileSync(resolve(here, '../package.json'), 'utf8'))
console.log(`openapi-typescript 声明版本：${pkg.devDependencies['openapi-typescript']}`)

const ast = await openapiTS(new URL('file://' + inputPath))
writeFileSync(outPath, '// 由 scripts/generate.mjs 从 backend/app/target/openapi.json 生成，勿手改\n' + astToString(ast))
console.log(`✓ 已生成 ${outPath}`)
