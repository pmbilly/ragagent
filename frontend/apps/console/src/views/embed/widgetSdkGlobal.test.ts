import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

/**
 * 源码扫描守卫：widget 对外暴露的全局对象名。
 *
 * 对外全局名必须是 RagAgent（集成方照文档调 init/open/…）；若回退上游旧名
 * WeKnora，集成方照文档写 `RagAgent.init()` 即 TypeError，且不保留别名。
 * widget 是独立发布物（纯 JS，不在 vue-tsc / 单测构建面内），这类漂移只能靠扫描源码钉住。
 *
 * 注意范围：这里只钉「对外全局名」。localStorage 键（WeKnora_theme 等）、postMessage
 * 协议常量（weknora-host / weknora-embed）、宿主骨架 CSS 类仍沿用旧前缀，不在本守卫内。
 */
const widgetSource = readFileSync(
  new URL('../../../../../public/ragagent-widget.js', import.meta.url),
  'utf8',
)

test('widget 对外暴露全局名 RagAgent', () => {
  assert.match(widgetSource, /global\.RagAgent = api;/)
})

test('安全模式取票禁用缓存（凭据不得命中浏览器缓存）', () => {
  assert.match(widgetSource, /cache:\s*'no-store'/,
    'tokenEndpoint fetch 必须带 cache: no-store，否则浏览器可能复用缓存的旧会话票')
})

test('widget 不再挂 WeKnora 旧全局名（改名不保留别名）', () => {
  assert.doesNotMatch(widgetSource, /\bWeKnora\b/)
})

test('只递票模式：data-iframe 指向宿主自己的 iframe（身份模式下内嵌布局的取票通道）', () => {
  assert.match(widgetSource, /data-iframe/, 'legacy data-* 属性必须可配 data-iframe')
  assert.match(widgetSource, /opts\.iframe/, 'init({iframe}) 与 data-iframe 等价')
})

test('宿主身份联动 API：refreshIdentity / logout 必须存在且同时挂到 init 实例与全局面', () => {
  assert.match(widgetSource, /function refreshIdentity\(\)/)
  assert.match(widgetSource, /function logout\(\)/)
  assert.match(widgetSource, /refreshIdentity: refreshIdentity,/)
  assert.match(widgetSource, /logout: logout,/)
  assert.match(widgetSource, /refreshIdentity: function \(\) \{ if \(instance\) instance\.refreshIdentity\(\); \},/)
  assert.match(widgetSource, /logout: function \(\) \{ if \(instance\) instance\.logout\(\); \},/)
})

test('取票失败分类事件：401 -> login_required，其余 -> token_error；登出 -> identity_reset', () => {
  assert.match(widgetSource, /type: status === 401 \? 'login_required' : 'token_error',/)
  assert.match(widgetSource, /type: 'identity_reset',/)
})

test('身份模式事件：挂件的 login_requested 以装载器事件转发给宿主（浮窗与只递票两条路径）', () => {
  assert.match(widgetSource, /emit\('login_requested', \{ channelId: channelId \}\)/)
  assert.match(widgetSource, /e\.data\.type === 'login_requested'\) emit\('login_requested'/)
})
