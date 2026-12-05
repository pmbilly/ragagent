import assert from 'node:assert/strict'
import { readSource, sourceRoots } from '../../../testSupport/sourcePaths.ts'
import { readFileSync } from 'node:fs'
import test from 'node:test'

/**
 * 源码扫描守卫：MCP 认证方式的取值必须与后端枚举 `McpAuthType` 的线上值一致。
 *
 * 后端线上值（`@JsonValue`，契约 §1.7「枚举输出小写字符串」）：
 * `""`（none）/ `api_key` / `bearer` / `oauth` —— **不是 camel**。
 *
 * 取值必须逐字匹配枚举：`'apiKey'` 之类 camel 写法无法被后端 `fromValue` 识别，
 * 会导致鉴权策略静默为空。后端侧配套：`McpAuthType.parseStrict`（写侧未知值 400）
 * 与 `McpAuthTypeTest`。
 */
const dialog = readSource('views/settings/components/McpServiceDialog.vue')
const api = readSource('api/mcp-service.ts')

test('MCP 认证方式取值用后端枚举值 api_key（非 camel）', () => {
  assert.match(dialog, /value: 'api_key'/, '认证方式 pill 取值应为 api_key')
  assert.match(dialog, /authType = 'api_key'/, 'JSON 导入识别到 Authorization 头时应填 api_key')
  assert.match(dialog, /authType === 'api_key'/, '表单分支/凭证卡/保存条件应按 api_key 判断')
  assert.match(api, /'api_key'/, 'API 类型联合应含 api_key')
})

test('MCP 认证方式不再出现 camel 取值（apiKey）', () => {
  // 只查"authType 上下文里的 camel 取值"——凭证字段名（key: 'apiKey'）是另一层，合法。
  assert.doesNotMatch(dialog, /authType[^\n]*'apiKey'/)
  assert.doesNotMatch(api, /authType\?:[^\n]*'apiKey'/)
})
