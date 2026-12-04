import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const source = readFileSync(new URL('./AgentList.vue', import.meta.url), 'utf8')

test('builtin agents expose no favorite button', () => {
  const buttons = source.match(/<button[^>]*class="agent-favorite-star"[\s\S]*?<\/button>/g) ?? []
  assert.equal(buttons.length, 2)
  for (const button of buttons) {
    assert.match(button, /v-if="!agent\.builtin"/)
  }
})

test('favorite handler ignores builtin agents', () => {
  assert.match(source, /if \(agent\.builtin\) return/)
})
