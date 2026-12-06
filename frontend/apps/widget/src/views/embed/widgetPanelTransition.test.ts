import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

/**
 * 面板开关守卫：只动 transform / opacity，关闭先播完再隐藏；
 * 浮标图标与 ✕ 分层交叉切换，且尊重 prefers-reduced-motion。
 */
const widget = readFileSync(new URL('../../../../../public/ragagent-widget.js', import.meta.url), 'utf8')

const styleBlock = widget.slice(
  widget.indexOf('function ensurePanelStyle'),
  widget.indexOf('function buildBootShield'),
)
const panelSetup = widget.slice(
  widget.indexOf('var panelIsTop'),
  widget.indexOf('var iframe = document.createElement'),
)
const openClose = widget.slice(
  widget.indexOf('function animatePanel'),
  widget.indexOf('function open()'),
)

test('面板开关走 opacity/transform 过渡，并支持减少动效', () => {
  assert.match(styleBlock, /\.ragagent-panel\{[^}]*opacity:0/)
  assert.match(styleBlock, /\.ragagent-panel\.ragagent-panel--open\{[^}]*opacity:1/)
  assert.match(styleBlock, /transition:opacity \.2s/)
  assert.match(styleBlock, /\.ragagent-panel\.ragagent-panel--closing\{[^}]*\.14s/)
  assert.match(styleBlock, /@media \(prefers-reduced-motion: reduce\)/)
  assert.match(styleBlock, /transform:none/)
})

test('起落方向对着浮标：底部上移、顶部下移，锚点落在浮标那一角', () => {
  assert.match(panelSetup, /panelIsTop \? '-12px' : '12px'/)
  assert.match(panelSetup, /transformOrigin = \(panelIsTop \? 'top' : 'bottom'\)/)
  assert.match(panelSetup, /\(panelIsLeft \? 'left' : 'right'\)/)
})

test('浮标图标与关闭图标分层交叉切换', () => {
  assert.match(styleBlock, /\.ragagent-launcher--open \.ragagent-launcher__layer--close\{opacity:1/)
  assert.match(widget, /className = 'ragagent-launcher__layer ragagent-launcher__layer--icon'/)
  assert.match(widget, /className = 'ragagent-launcher__layer ragagent-launcher__layer--close'/)
})

test('关闭先播动画再隐藏，连点不会把刚打开的面板藏掉', () => {
  assert.match(openClose, /if \(panelOpen === open\) return/)
  assert.match(openClose, /panel\.classList\.add\('ragagent-panel--closing'\)/)
  assert.match(openClose, /if \(!panelOpen\) \{\s*panel\.style\.display = 'none'/)
  assert.doesNotMatch(openClose, /panel\.style\.display = panelOpen \? 'block' : 'none'/)
})
