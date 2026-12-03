import { idOf } from '@ragagent/shared-utils/id'

/**
 * Tenant-id helpers shared by the auth store / tenant switcher / preference
 * writer. Tenant primary keys are bigint on the wire and MUST stay decimal
 * strings in the browser — Number() rounds anything above 2^53.
 */

/**
 * Normalise a value read back from localStorage into a tenant id.
 *
 * Accepts only non-empty decimal strings; "0" is the backend's "clear the
 * last-active preference" sentinel and therefore not a real tenant. Anything
 * else (legacy "null"/"undefined"/NaN, a rounded number that already lost
 * precision, a non-numeric string) is treated as absent.
 */
export function normalizeSelectedTenantId(raw: unknown): string | null {
  const id = idOf(raw).trim()
  if (id === '' || id === '0') return null
  return /^\d+$/.test(id) ? id : null
}

/**
 * Build the PATCH /auth/me/preferences payload for "last active tenant".
 *
 * null means "switch back to home": send the string sentinel "0" so the
 * backend clears the preference. A real tenant id is sent verbatim (never
 * coerced through Number) so big ids stay exact.
 */
export function buildLastActiveTenantPreference(
  tenantId: string | null | undefined,
): { lastActiveTenantId: string } {
  const id = idOf(tenantId)
  return { lastActiveTenantId: id === '' ? '0' : id }
}