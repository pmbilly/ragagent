import { get, post } from '../utils/request.ts'
import type { components } from '@ragagent/api-client'

/**
 * MCP 授权/审批的最小共享面：会话里弹出的授权卡与工具审批卡要用它。
 *
 * <p>MCP 服务目录的 CRUD 在 console 的 `apps/console/src/api/mcp-service.ts`。</p>
 */
export const MCP_OAUTH_CALLBACK_PATH = '/api/admin/v1/mcp-oauth/callback'

export async function getMCPOAuthStatus(
  serviceId: string,
  authorizationAttempt?: string,
): Promise<boolean> {
  const query = authorizationAttempt
    ? `?authorizationAttempt=${encodeURIComponent(authorizationAttempt)}`
    : ''
  const response: any = await get(`/api/admin/v1/mcp-services/${serviceId}/oauth/status${query}`)
  return Boolean(response?.authorized ?? response)
}

export async function resolveMCPOAuth(
  pendingId: string,
  body: { serviceId: string; decision?: 'authorize' | 'cancel' },
): Promise<void> {
  await post(`/api/admin/v1/agent/mcp-oauth-resolutions/${encodeURIComponent(pendingId)}`, body)
}

export async function cancelMCPOAuth(pendingId: string): Promise<void> {
  await post(`/api/admin/v1/agent/mcp-oauth-resolutions/${encodeURIComponent(pendingId)}/cancel`, {})
}

export async function resolveToolApproval(
  pendingId: string,
  body: { decision: 'approve' | 'reject'; modifiedArgs?: Record<string, unknown>; reason?: string },
): Promise<void> {
  await post(`/api/admin/v1/agent/tool-approvals/${encodeURIComponent(pendingId)}`, body)
}

export async function refreshMCPMetadata(id: string): Promise<unknown> {
  return post(`/api/admin/v1/mcp-services/${id}/metadata/refresh`, {})
}

export type MCPOAuthAuthorization = Omit<components['schemas']['AuthorizationUrl'], 'expiresAt'> & {
  expiresAt: string | null
  [key: string]: unknown
} & Required<Pick<components['schemas']['AuthorizationUrl'], 'authorizationAttempt' | 'authorizationUrl'>>

export async function getMCPOAuthAuthorizeURL(
  serviceId: string,
  body: { redirectUri: string; frontendRedirect?: string },
): Promise<MCPOAuthAuthorization> {
  const data: any = await post(`/api/admin/v1/mcp-services/${serviceId}/oauth/authorize-url`, body)
  return {
    authorizationUrl: data?.authorizationUrl ?? '',
    authorizationAttempt: data?.authorizationAttempt ?? '',
    expiresAt: data?.expiresAt ?? null,
  }
}
