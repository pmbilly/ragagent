import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readSource } from '../../testSupport/sourcePaths.ts'

/**
 * 切会话 / 新开会话的过渡守卫：
 *   旧对话先退场（120ms），再换 session；历史返回后消息列表整体淡入（160ms）。
 * 只动 opacity/transform，减少动效时直接切换。
 */
const page = readSource('views/embed/EmbedPage.vue')
const core = readSource('views/embed/EmbedChatCore.vue')

const runSwitch = page.slice(page.indexOf('const runChatSwitch'), page.indexOf('// 一旦撤过骨架'))

test('切换前的退场由统一入口计时，减少动效时直接切', () => {
  assert.match(runSwitch, /if \(prefersReducedMotion\(\)\) \{/)
  assert.match(runSwitch, /window\.setTimeout\(/)
  assert.match(runSwitch, /\}, 120\)/)
  assert.match(page, /if \(!chatHasMessages\.value \|\| chatSwitching\.value\) return/)
  assert.match(
    page,
    /const applySelectSession = \(item: EmbedVisitorSessionSummary\) => \{\s*if \(chatSwitching\.value\) return/,
  )
})

test('新开会话与会话切换都先退场再换 session', () => {
  assert.match(
    page,
    /runChatSwitch\(\(\) => \{\s*sessionTitle\.value = ''\s*startNewSession\(\)\s*\}\)/,
  )
  assert.match(
    page,
    /runChatSwitch\(\(\) => \{[\s\S]{0,240}chatLoadingHistory\.value = true[\s\S]{0,120}selectSession\(item\.id, item\.sig\)/,
  )
})

test('退场只动 opacity/transform，且减少动效时不位移', () => {
  assert.match(page, /:class="\{ 'embed-chat-wrap--leaving': chatSwitching \}"/)
  assert.match(
    page,
    /\.embed-chat-wrap--leaving \{[\s\S]{0,120}opacity: 0;[\s\S]{0,120}transform: translateY\(6px\)/,
  )
  assert.match(
    page,
    /@media \(prefers-reduced-motion: reduce\) \{\s*\.embed-chat-wrap \{\s*transition: none;\s*\}\s*\.embed-chat-wrap--leaving \{\s*opacity: 1;\s*transform: none;/,
  )
})

test('历史返回后消息列表整体淡入，骨架不再硬切', () => {
  assert.match(core, /<div v-if="messagesList\.length > 0" class="embed-chat__list">/)
  assert.match(core, /\.embed-chat__list \{[\s\S]{0,120}animation: embed-list-in 0\.16s/)
  assert.match(core, /@keyframes embed-list-in/)
  assert.match(
    core,
    /@media \(prefers-reduced-motion: reduce\) \{[\s\S]{0,160}\.embed-chat__list \{\s*animation: none;/,
  )
})
