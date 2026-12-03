import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

/**
 * 宿主装载器对「embed URL 发生 302」的兼容（dev：console 5173 → widget 5174；
 * 线上：CDN/域名跳转）。targetOrigin 若固定在配置 URL 的 origin 上，浏览器会因
 * 最终文档 origin 不同而丢弃 postMessage；这里钉住 trust-on-first-use。
 */
const widget = readFileSync(new URL('../../../../../public/ragagent-widget.js', import.meta.url), 'utf8')

test('iframe origin 由首条消息固定，而不是假定配置 URL 的 origin', () => {
  const trust = widget.slice(widget.indexOf('function isTrustedOrigin'), widget.indexOf('function targetWindow'))
  assert.match(trust, /if \(iframeOrigin\) return origin === iframeOrigin/)
  assert.match(trust, /iframeOrigin = origin/)
})

test('postMessage 优先使用 iframe 实际 origin，且不回落 *', () => {
  const post = widget.slice(widget.indexOf('function postToIframe'), widget.indexOf('// Token fetch failed'))
  assert.match(post, /postMessage\(message, iframeOrigin \|\| embedOrigin \|\| '\/'\)/)
  assert.doesNotMatch(post, /postMessage\([^)]*,\s*'\*'\)/)
})

test('load 事件不得预设 iframeOrigin 为配置 origin（redirect 后是错的）', () => {
  const load = widget.slice(widget.indexOf("iframe.addEventListener('load'"), widget.indexOf('document.body.appendChild(launcher)'))
  assert.doesNotMatch(load, /iframeOrigin = embedOrigin/)
})