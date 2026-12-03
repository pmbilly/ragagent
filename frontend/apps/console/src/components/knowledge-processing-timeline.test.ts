import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const source = readFileSync(join(here, 'knowledge-processing-timeline.vue'), 'utf8')

test('counts skipped stages when determining the current stage', () => {
  const currentStageIndex = source.slice(
    source.indexOf('const currentStageIndex'),
    source.indexOf('function formatDuration'),
  )

  assert.match(currentStageIndex, /status === 'done' \|\| s\.status === 'skipped'/)
  assert.match(currentStageIndex, /Math\.min\(traversed \+ 1, stages\.value\.length\)/)
})

test('counts skipped stages in the completed stage total', () => {
  const stagesStatDisplay = source.slice(
    source.indexOf('const stagesStatDisplay'),
    source.indexOf('const postprocessTaskStats'),
  )

  assert.match(stagesStatDisplay, /status === 'done' \|\| s\.status === 'skipped'/)
  assert.match(stagesStatDisplay, /value: `\$\{completedCount\}\/\$\{total\}`/)
})

test('parser rule summary reads camelCase fileTypes from stored processOverrides', () => {
  // 实锤：落库是 `fileTypes`（ParserEngineRule 契约），读到 snake `file_types`
  // 时每条规则都渲染成 `→builtin`，且当前文件类型匹配不到。
  const formatter = source.slice(
    source.indexOf('function formatParserRulesForCurrentFile'),
    source.indexOf('// Human-readable summary'),
  )

  assert.match(formatter, /rule\.fileTypes \?\? rule\.file_types \?\? \[\]/)
  assert.match(formatter, /fileTypesOf\(rule\)\.some/)
  assert.match(formatter, /fileTypesOf\(r\)\.join\('\/'\)/)
})
