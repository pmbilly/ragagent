import assert from 'node:assert/strict'
import test from 'node:test'

import { hasId, idOf, sameId } from './id'

// 2^53 + 1: the first integer that a JS number cannot represent exactly.
const ABOVE_SAFE_INTEGER = '9007199254740993'
const ABOVE_SAFE_INTEGER_NEXT = '9007199254740995'

test('idOf keeps decimal strings exact above 2^53', () => {
  assert.equal(idOf(ABOVE_SAFE_INTEGER), ABOVE_SAFE_INTEGER)
  assert.equal(idOf(ABOVE_SAFE_INTEGER_NEXT), ABOVE_SAFE_INTEGER_NEXT)
  assert.equal(idOf('000123'), '000123')
  assert.equal(idOf(0), '0')
  assert.equal(idOf('0'), '0')
  assert.equal(idOf(''), '')
})

test('idOf normalises missing values to the empty string', () => {
  assert.equal(idOf(null), '')
  assert.equal(idOf(undefined), '')
})

test('sameId compares exact strings, not rounded numbers', () => {
  assert.equal(sameId(ABOVE_SAFE_INTEGER, ABOVE_SAFE_INTEGER), true)
  assert.equal(sameId(ABOVE_SAFE_INTEGER, ABOVE_SAFE_INTEGER_NEXT), false)
  // Number() would round 9007199254740993 down to 9007199254740992.
  assert.equal(Number(ABOVE_SAFE_INTEGER), 9007199254740992)
  assert.equal(sameId(9007199254740992, ABOVE_SAFE_INTEGER), false)
  assert.equal(sameId('42', 42), true)
  assert.equal(sameId('42', '042'), false)
})

test('hasId rejects missing values but keeps legitimate decimal strings', () => {
  assert.equal(hasId('0'), true)
  assert.equal(hasId(0), true)
  assert.equal(hasId(''), false)
  assert.equal(hasId(null), false)
  assert.equal(hasId(undefined), false)
})