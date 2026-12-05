import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

/**
 * 源码扫描守卫：public/ 下的 widget 是独立发布物（纯 JS，不在 vue-tsc / 单测构建面内），
 * 公开 config 契约漂移不会被类型检查发现。
 *
 * 现行真不变量（守卫按它写）：
 *  - **外壳形状可变**（裸对象 / `{code,message,data}`）⇒ widget 必须两种都吃；
 *    （嵌入脚本一旦发布就散落在第三方页面、无法统一升级）
 *  - **内层键名恒为 camelCase** ⇒ snake 键读法永久禁止。
 */
const widgetSource = readFileSync(
  new URL('../../../../../public/ragagent-widget.js', import.meta.url),
  'utf8',
)

test('widget 读取公开 config 用 camelCase 键（内层键名不变量）', () => {
  assert.match(widgetSource, /typeof cfg\.primaryColor === 'string'/)
  assert.match(widgetSource, /typeof cfg\.launcherIcon === 'string'/)
})

test('widget 兼容服务端两种外壳形状（裸对象 / {code,message,data}）', () => {
  // 外壳形状可能变化；嵌入脚本无法统一升级 ⇒ 必须两种都吃。
  assert.match(widgetSource, /var cfg = payload && payload\.data \? payload\.data : payload/)
})

test('widget 内层键名不带 snake（永久禁止的旧读法）', () => {
  // 用**通用 snake 模式**断言，而不是逐个列举键名 —— 两个原因：
  // ① 本守卫是源码扫描，"列举"会把 snake 字面量本身写进源码，反过来触发契约键守卫；
  // ② 通用模式更严格：任何 `cfg.xxx_yyy` 形态都拦得住。
  assert.doesNotMatch(widgetSource, /cfg\.[A-Za-z]+_[A-Za-z]+/)
})
