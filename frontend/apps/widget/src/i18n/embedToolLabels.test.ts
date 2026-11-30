import assert from 'node:assert/strict'
import { test } from 'node:test'

import { TOOL_NAME_KEYS } from '../../../../packages/chat-kit/src/utils/agent-tool-labels.ts'
import zhCNBundle from './locales/zh-CN.ts'

function collectLeafKeys(tree: unknown, prefix = '', out = new Set<string>()): Set<string> {
  for (const [key, value] of Object.entries((tree || {}) as Record<string, unknown>)) {
    const path = prefix ? `${prefix}.${key}` : key
    if (value && typeof value === 'object' && !Array.isArray(value)) collectLeafKeys(value, path, out)
    else out.add(path)
  }
  return out
}

/** chat-kit 的工具名映射直接引用这两个命名空间，访客语言包缺键时只会静默回落成键名。 */
test('访客语言包覆盖 chat-kit 引用的全部工具名文案键', () => {
  const keys = collectLeafKeys(zhCNBundle)
  const missing = Object.entries(TOOL_NAME_KEYS)
    .filter(([, i18nKey]) => !keys.has(i18nKey))
    .map(([toolName, i18nKey]) => `${toolName} -> ${i18nKey}`)

  assert.deepEqual(missing, [], `访客语言包缺少工具名文案：\n${missing.join('\n')}`)
})
