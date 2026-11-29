import { get } from '@ragagent/chat-kit/utils/request.ts'

// AuditAction mirrors audit/domain/AuditAction's namespaced action
// enum. The dot prefix (`rbac.`) is deliberate — future PRs will add
// `kb.*` / `agent.*` namespaces without a schema change, and the
// backend already treats this column as an opaque string. Keep this
// list in sync with audit/domain/AuditAction.
export type AuditAction =
  | 'rbac.member_added'
  | 'rbac.member_removed'
  | 'rbac.member_role_changed'
  | 'rbac.member_left'
  | 'rbac.access_denied'
  | string // forward-compat: future namespaces shouldn't break the type

export type AuditOutcome = 'accepted' | 'success' | 'failed' | 'partial' | 'canceled' | 'denied'

// AuditLog mirrors audit/domain/AuditLog. `details` is the JSONB
// blob — for role changes it carries `{"old_role":..., "new_role":...}`,
// for access_denied it carries `{"requiredRole":...}`. We keep it as
// an opaque record so future detail shapes don't need a frontend
// breaking change.
export interface AuditLog {
  id: string
  tenantId: number
  actorUserId: string
  actorRole: string
  action: AuditAction
  scopeType: string
  scopeId: string
  targetType: string
  targetId: string
  targetUserId: string
  requestPath: string
  requestMethod: string
  outcome: AuditOutcome
  details: Record<string, unknown> | string | null
  createdAt: string
}

export interface ListAuditLogResponse {
  items: AuditLog[]
  nextCursor: number
}

export interface ListAuditLogParams {
  // Cursor: rows with id < afterId, newest first. Pass the
  // previous response's `nextCursor`. Omit on first page.
  afterId?: number
  // Page size, 1–100. Server defaults to 50 if omitted.
  limit?: number
  // Optional filters; backend matches on equality.
  action?: AuditAction
  outcome?: AuditOutcome
  actor?: string
}

/**
 * List the per-tenant audit log. Cursor-paginated by descending id.
 * Backend: GET /api/admin/v1/tenants/:id/audit-logs (Admin+).
 *
 * The first call should pass no cursor. Each subsequent page should
 * pass `afterId = previousResponse.nextCursor` until nextCursor
 * comes back as 0 (no older rows).
 */
export async function listAuditLog(
  tenantId: number,
  params: ListAuditLogParams = {},
): Promise<ListAuditLogResponse> {
  const qs = new URLSearchParams()
  if (params.afterId) qs.append('afterId', String(params.afterId))
  if (params.limit) qs.append('limit', String(params.limit))
  if (params.action) qs.append('action', params.action)
  if (params.outcome) qs.append('outcome', params.outcome)
  if (params.actor) qs.append('actor', params.actor)
  const tail = qs.toString()
  const url = `/api/admin/v1/tenants/${tenantId}/audit-logs${tail ? '?' + tail : ''}`
  return (await get(url)) as unknown as ListAuditLogResponse
}
