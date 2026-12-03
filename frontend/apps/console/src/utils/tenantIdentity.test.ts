import assert from 'node:assert/strict'
import test from 'node:test'

import { idOf } from '@ragagent/shared-utils/id'
import {
  buildLastActiveTenantPreference,
  normalizeSelectedTenantId,
} from './tenantIdentity.ts'

const BIG_TENANT_ID = '9007199254740993' // 2^53 + 1

test('normalizeSelectedTenantId keeps >2^53 tenant ids exact', () => {
  assert.equal(normalizeSelectedTenantId(BIG_TENANT_ID), BIG_TENANT_ID)
  assert.notEqual(normalizeSelectedTenantId(BIG_TENANT_ID), String(Number(BIG_TENANT_ID)))
})

test('normalizeSelectedTenantId rejects clear sentinel and junk from localStorage', () => {
  assert.equal(normalizeSelectedTenantId('0'), null)
  assert.equal(normalizeSelectedTenantId(0), null)
  assert.equal(normalizeSelectedTenantId(''), null)
  assert.equal(normalizeSelectedTenantId(null), null)
  assert.equal(normalizeSelectedTenantId(undefined), null)
  assert.equal(normalizeSelectedTenantId('null'), null)
  assert.equal(normalizeSelectedTenantId('undefined'), null)
  assert.equal(normalizeSelectedTenantId('12abc'), null)
})

test('buildLastActiveTenantPreference sends exact string ids and "0" to clear', () => {
  assert.deepEqual(buildLastActiveTenantPreference(BIG_TENANT_ID), {
    lastActiveTenantId: BIG_TENANT_ID,
  })
  assert.deepEqual(buildLastActiveTenantPreference(null), { lastActiveTenantId: '0' })
  assert.deepEqual(buildLastActiveTenantPreference(''), { lastActiveTenantId: '0' })
  // The payload must be a JSON string, never a rounded number.
  assert.equal(
    JSON.stringify(buildLastActiveTenantPreference(BIG_TENANT_ID)),
    `{"lastActiveTenantId":"${BIG_TENANT_ID}"}`,
  )
})

test('tenant-scoped URL paths interpolate ids without Number coercion', () => {
  const path = `/api/admin/v1/tenants/${idOf(BIG_TENANT_ID)}/members`
  assert.equal(path, `/api/admin/v1/tenants/${BIG_TENANT_ID}/members`)
  assert.equal(path.includes('9007199254740992'), false)
})

test('localStorage round-trip preserves the exact tenant id string', () => {
  const storage = new Map<string, string>()
  const key = 'ragagent_selected_tenantId'
  const rawId = idOf(BIG_TENANT_ID)
  storage.set(key, rawId)

  const restored = normalizeSelectedTenantId(storage.get(key))
  assert.equal(restored, BIG_TENANT_ID)
  assert.equal(JSON.stringify({ selectedTenantId: restored }), `{"selectedTenantId":"${BIG_TENANT_ID}"}`)
})