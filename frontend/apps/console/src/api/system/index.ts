import { get, post, put, del, patch, postUpload } from '@ragagent/chat-kit/utils/request.ts'
import type { CreatedTenantAPIKey, TenantAPIKey, TenantAPIKeyCapability } from '@/api/tenant/index.ts'

export type CreatePlatformAPIKeyPayload = components['schemas']['PlatformAPIKeyCreateRequest'] & Required<Pick<components['schemas']['PlatformAPIKeyCreateRequest'], 'capabilities' | 'name'>>

export async function listPlatformAPIKeys(): Promise<TenantAPIKey[]> {
  return await get('/api/admin/v1/system/admin/api-keys') as unknown as TenantAPIKey[]
}

export async function createPlatformAPIKey(
  payload: CreatePlatformAPIKeyPayload,
): Promise<CreatedTenantAPIKey> {
  return await post('/api/admin/v1/system/admin/api-keys', payload) as unknown as CreatedTenantAPIKey
}

export async function deletePlatformAPIKey(keyId: string): Promise<void> {
  await del(`/api/admin/v1/system/admin/api-keys/${keyId}`)
}

export type SystemInfo = components['schemas']['SystemInfoResponse'] & Required<Pick<components['schemas']['SystemInfoResponse'], 'version'>>

export type DeploymentCapability = components['schemas']['DeploymentCapability'] & Required<Pick<components['schemas']['DeploymentCapability'], 'reason' | 'supported'>>

export type DeploymentCapabilitiesResponse = components['schemas']['DeploymentCapabilitiesData'] & Required<Pick<components['schemas']['DeploymentCapabilitiesData'], 'capabilities' | 'edition'>>

export function getDeploymentCapabilities(): Promise<DeploymentCapabilitiesResponse> {
  return get('/api/admin/v1/system/capabilities')
}

export interface PlaceholderDefinition {
  name: string
  label: string
  description: string
}

export interface PromptTemplate {
  id: string
  name: string
  description: string
  content: string
  user?: string
  hasKnowledgeBase?: boolean
  hasWebSearch?: boolean
  default?: boolean
  mode?: string
}

export interface PromptTemplatesConfig {
  systemPrompt: PromptTemplate[]
  contextTemplate: PromptTemplate[]
  // Rewrite templates — each template contains both content (system) + user fields
  rewrite: PromptTemplate[]
  // Fallback templates — fixed responses + model fallback prompts (mode: "model")
  fallback: PromptTemplate[]

  generateSessionTitle?: PromptTemplate[]
  generateSummary?: PromptTemplate[]
  keywordsExtraction?: PromptTemplate[]
  agentSystemPrompt?: PromptTemplate[]
  intentPrompts?: PromptTemplate[]
}

export function getSystemInfo(): Promise<SystemInfo> {
  return get('/api/admin/v1/system/info')
}

export async function getPromptTemplates(): Promise<{ data: PromptTemplatesConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await get('/api/admin/v1/tenants/kv/prompt-templates')) as unknown as PromptTemplatesConfig
  return { data: resp }
}

export type ParserEngineInfo = components['schemas']['RemoteEngineView'] & Required<Pick<components['schemas']['RemoteEngineView'], 'available' | 'description' | 'fileTypes' | 'name' | 'unavailableReason'>>

/** 解析引擎配置（引擎连接参数存空间；聊天附件解析策略在智能体中配置） */
export type MinerUParseMethod = 'auto' | 'ocr' | 'txt'

export type ParserEngineConfig = components['schemas']['ParserEngineCheckRequest']

export type ParserEnginesResponse = Omit<components['schemas']['ParserEnginesResponse'], 'engines'> & {
  engines: ParserEngineInfo[]
}

export function getParserEngines(): Promise<ParserEnginesResponse> {
  return get('/api/admin/v1/system/parser-engines')
}

/** 使用当前填写的参数检测引擎可用性（不保存），用于填写新参数后即时测试 */
export function checkParserEngines(config: ParserEngineConfig): Promise<ParserEnginesResponse> {
  return post('/api/admin/v1/system/parser-engines/check', config)
}

export async function getParserEngineConfig(): Promise<{ data: ParserEngineConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await get('/api/admin/v1/tenants/kv/parser-engine-config')) as unknown as ParserEngineConfig
  return { data: resp }
}

export async function updateParserEngineConfig(config: ParserEngineConfig): Promise<{ data: ParserEngineConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await put('/api/admin/v1/tenants/kv/parser-engine-config', config)) as unknown as ParserEngineConfig
  return { data: resp }
}

export function reconnectDocReader(addr: string): Promise<ParserEnginesResponse> {
  return post('/api/admin/v1/system/docreader/reconnect', { addr })
}

// ---- 存储引擎配置（空间级，供文档/图片存储与 docreader 使用） ----

export interface StorageEngineConfig {
  defaultProvider: string // "local" | "minio" | "cos" | "tos" | "s3" | "oss" | "ks3" | "obs"
  local: { pathPrefix: string }
  minio: { mode: string; endpoint: string; accessKeyId: string; secretAccessKey: string; bucketName: string; useSsl: boolean; pathPrefix: string }
  cos: {
    secretId: string
    secretKey: string
    region: string
    bucketName: string
    appId: string
    pathPrefix: string
  }
  tos: {
    endpoint: string
    region: string
    accessKey: string
    secretKey: string
    bucketName: string
    pathPrefix: string
  }
  s3: {
    endpoint: string // optional for standard AWS S3
    region: string
    accessKey: string // both keys empty => AWS default credential chain
    secretKey: string
    bucketName: string
    pathPrefix: string
  }
  oss: {
    endpoint: string
    region: string
    accessKey: string
    secretKey: string
    bucketName: string
    pathPrefix: string
    useTempBucket: boolean
    tempBucketName: string
    tempRegion: string
  }
  ks3: {
    endpoint: string
    region: string
    accessKey: string
    secretKey: string
    bucketName: string
    pathPrefix: string
  }
  obs: {
    endpoint: string
    region: string
    accessKey: string
    secretKey: string
    bucketName: string
    pathPrefix: string
  }
}

export type StorageEngineStatusItem = components['schemas']['StorageEngineItemVo'] & Required<Pick<components['schemas']['StorageEngineItemVo'], 'available' | 'description' | 'name'>>

export type GetStorageEngineStatusResponse = Omit<components['schemas']['StorageEngineStatusRespVo'], 'engines'> & {
  engines: StorageEngineStatusItem[]
} & Required<Pick<components['schemas']['StorageEngineStatusRespVo'], 'allowedProviders' | 'minioEnvAvailable'>>

export async function getStorageEngineConfig(): Promise<{ data: StorageEngineConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await get('/api/admin/v1/tenants/kv/storage-engine-config')) as unknown as StorageEngineConfig
  return { data: resp }
}

// 注：KV 存储引擎配置的写入面不再提供；提供者凭据/连通性/默认走 storage-backends 行。
// 读面（getStorageEngineConfig）仍由编辑器资源 store 使用。

export function getStorageEngineStatus(): Promise<GetStorageEngineStatusResponse> {
  return get('/api/admin/v1/storage/engine-status')
}

export type StorageCheckRequest = Omit<components['schemas']['StorageEngineCheckRequest'], 'minio' | 'cos' | 'tos' | 's3' | 'oss' | 'ks3' | 'obs'> & {
  minio?: StorageEngineConfig['minio']
  cos?: StorageEngineConfig['cos']
  tos?: StorageEngineConfig['tos']
  s3?: StorageEngineConfig['s3']
  oss?: StorageEngineConfig['oss']
  ks3?: StorageEngineConfig['ks3']
  obs?: StorageEngineConfig['obs']
} & Required<Pick<components['schemas']['StorageEngineCheckRequest'], 'provider'>>

export type StorageCheckResponse = components['schemas']['StorageCheckRespVo'] & Required<Pick<components['schemas']['StorageCheckRespVo'], 'bucketCreated' | 'message' | 'ok'>>

export function checkStorageEngine(req: StorageCheckRequest): Promise<StorageCheckResponse> {
  return post('/api/admin/v1/storage/engine-check', req)
}

// ---- System Admin Management ----

export type SystemAdminUser = components['schemas']['UserInfoVo'] & Required<Pick<components['schemas']['UserInfoVo'], 'createdAt' | 'email' | 'id' | 'isActive' | 'isSystemAdmin' | 'updatedAt' | 'username'>>

export type PromoteUserRequest = components['schemas']['RevokeRequest'] & Required<Pick<components['schemas']['RevokeRequest'], 'userId'>>

export type RevokeSystemAdminRequest = components['schemas']['RevokeRequest'] & Required<Pick<components['schemas']['RevokeRequest'], 'userId'>>

export type ListSystemAdminsResponse = Omit<components['schemas']['SystemAdminListResponse'], 'admins'> & {
  admins: SystemAdminUser[]
} & Required<Pick<components['schemas']['SystemAdminListResponse'], 'total'>>

/**
 * Promote a user to system administrator.
 *
 * Identify the target either by userId (UUID, for API clients) or
 * email (the human-friendly path used by the SystemAdmin UI). Backend
 * accepts whichever is provided; userId wins when both are set.
 *
 * Backend handler (system.go) returns the updated UserInfo directly as
 * the response body — no {data: ...} wrapping. The shared axios
 * interceptor in utils/request.ts unwraps response.data at the
 * interceptor layer, so the resolved value here IS the UserInfo.
 *
 * The `as unknown as T` cast is the project-wide pattern for telling
 * TS "trust me, the interceptor unwraps this" — see api/auth/index.ts
 * for the same convention. A naked `Promise<T>` annotation would
 * compile (sometimes — vue-tsc is inconsistent on AxiosResponse vs
 * inline interface assignability) but is fragile.
 */
export type PromoteUserToSystemAdminRequest = components['schemas']['PromoteRequest']

export async function promoteUserToSystemAdmin(
  req: PromoteUserToSystemAdminRequest,
): Promise<SystemAdminUser> {
  const response = await post('/api/admin/v1/system/admin/promote', req)
  return response as unknown as SystemAdminUser
}

/**
 * Revoke system administrator privileges from a user.
 * Same wrapping convention as promoteUserToSystemAdmin.
 */
export async function revokeSystemAdmin(userId: string): Promise<SystemAdminUser> {
  const response = await post('/api/admin/v1/system/admin/revoke', { userId: userId })
  return response as unknown as SystemAdminUser
}

/**
 * List all system administrators (paginated).
 * Returns {total, admins[]} directly — no {data: ...} wrapping.
 */
export async function listSystemAdmins(
  params?: { offset?: number; limit?: number },
): Promise<ListSystemAdminsResponse> {
  // The shared `get` helper doesn't accept a config object, so we
  // assemble the query string manually. Both params are optional;
  // the server applies sane defaults (offset=0, limit=50, max=200).
  const qs = new URLSearchParams()
  if (params?.offset != null) qs.set('offset', String(params.offset))
  if (params?.limit != null) qs.set('limit', String(params.limit))
  const suffix = qs.toString() ? `?${qs.toString()}` : ''
  const response = await get(`/api/admin/v1/system/admin/list${suffix}`)
  return response as unknown as ListSystemAdminsResponse
}

export type ResetUserPasswordRequest = components['schemas']['ResetPasswordRequest'] & Required<Pick<components['schemas']['ResetPasswordRequest'], 'email' | 'newPassword'>>

/**
 * Replace another user's password and revoke all of their active sessions.
 * The backend route is restricted to SystemAdmin callers and rejects attempts
 * to reset the caller's own password.
 */
export async function resetUserPassword(req: ResetUserPasswordRequest): Promise<void> {
  await post('/api/admin/v1/system/admin/users/reset-password', req)
}

export type CreateSystemUserRequest = components['schemas']['CreateUserRequest'] & Required<Pick<components['schemas']['CreateUserRequest'], 'email' | 'username'>>

export type CreateSystemUserResponse = Omit<components['schemas']['CreateUserResponse'], 'user'> & {
  user: SystemAdminUser
}

export type CreateSystemUserResult = Omit<components['schemas']['CreateUserResponse'], 'user'> & {
  user: SystemAdminUser
  created: boolean
  generatedPassword?: string
}

/**
 * Provision a new local user account (SystemAdmin only).
 * The backend answers 201 on create and 200 on the idempotent retry with
 * the same CreateSystemUserResponse body. The status is projected onto
 * `created`.
 */
export async function createSystemUser(req: CreateSystemUserRequest): Promise<CreateSystemUserResult> {
  const response = await post<CreateSystemUserResponse>('/api/admin/v1/system/admin/users/create', req)
  return { ...response, created: response.$httpStatus === 201 }
}

// ---- System Settings (P1) ----

/**
 * SystemSettingItem mirrors types.SystemSetting on the backend, exactly
 * as the JSON API serialises it (no `data: ...` wrapping; see
 * utils/request.ts:97 — the axios interceptor unwraps response.data
 * project-wide). New fields here MUST also be added to backend
 * common/settings/SystemSettingRegistry.
 *
 * `value` is typed as `unknown` because the underlying JSONB column can
 * hold an int / string / bool depending on `valueType`. Callers narrow
 * via the valueType field (`'int' | 'string' | 'bool'`).
 */
export type SystemSettingItem = Omit<components['schemas']['SystemSettingResponse'], 'value'> & {
  value: unknown
} & Required<Pick<components['schemas']['SystemSettingResponse'], 'category' | 'description' | 'id' | 'isSecret' | 'key' | 'lastModifiedBy' | 'requiresRestart' | 'valueType'>>

/**
 * List every system setting row (system-scope, not tenant-scope).
 * Backend returns the array directly; we cast through `unknown` to match
 * the project-wide axios contract (see utils/request.ts:97).
 */
export async function listSystemSettings(): Promise<SystemSettingItem[]> {
  const response = await get('/api/admin/v1/system/admin/settings')
  return response as unknown as SystemSettingItem[]
}

/**
 * Fetch a single system setting by key. Throws (via the axios interceptor)
 * if the key is unknown to the registry, or if the row is not yet persisted.
 */
export async function getSystemSetting(key: string): Promise<SystemSettingItem> {
  const response = await get(`/api/admin/v1/system/admin/settings/${encodeURIComponent(key)}`)
  return response as unknown as SystemSettingItem
}

/**
 * Persist a new value for `key`. The backend validates the value against
 * the registry-declared valueType and rejects mismatches with 400; the
 * error message is surfaced via err.message (see utils/request.ts:209).
 *
 * Successful updates emit an audit row (action=system.setting_changed)
 * carrying old/new values for forensics.
 */
export async function updateSystemSetting(
  key: string,
  value: unknown,
): Promise<SystemSettingItem> {
  const response = await put(
    `/api/admin/v1/system/admin/settings/${encodeURIComponent(key)}`,
    { value },
  )
  return response as unknown as SystemSettingItem
}

/**
 * Reset a system setting back to its ENV / built-in default by deleting
 * the DB override row. Idempotent — resetting a key that was never
 * persisted resolves successfully.
 */
export async function resetSystemSetting(key: string): Promise<void> {
  await del(`/api/admin/v1/system/admin/settings/${encodeURIComponent(key)}`)
}

/**
 * Result of POST /system/admin/tenants/apply-default-storage-quota.
 * `affected` is the count of tenant rows whose storage_quota was
 * overwritten; `quotaBytes` is the value written.
 */
export type ApplyDefaultStorageQuotaResult = components['schemas']['StorageQuotaApplyResponse'] & Required<Pick<components['schemas']['StorageQuotaApplyResponse'], 'affected' | 'quotaBytes' | 'quotaGb'>>

/**
 * Apply the current `tenant.default_storage_quotaGb` setting to every
 * existing tenant. Reads the resolved setting server-side (DB > ENV >
 * default), then writes that quota to every row. SystemAdmin only.
 *
 * Idempotent: running twice with the same setting has the same effect.
 */
export async function applyDefaultStorageQuotaToAllTenants(): Promise<ApplyDefaultStorageQuotaResult> {
  const response = await post('/api/admin/v1/system/admin/tenants/apply-default-storage-quota')
  return response as unknown as ApplyDefaultStorageQuotaResult
}

// ---- Platform Audit Log (system-scope) ----

// We reuse the AuditLog / ListAuditLogParams types from the tenant
// audit-log module — the row shape is identical, only the route
// differs (tenantId=0 rows aren't visible via the per-tenant endpoint).
// Re-exported here so SystemSettings.vue doesn't need to cross-import
// from a tenant-specific module to consume system-scope feeds.
export type {
  AuditLog,
  AuditAction,
  AuditOutcome,
  ListAuditLogParams,
  ListAuditLogResponse,
} from '@/api/tenant/audit-log.ts'

import type { ListAuditLogParams, ListAuditLogResponse } from '@/api/tenant/audit-log.ts'
import type { components } from '@ragagent/api-client'

/**
 * List the platform-wide audit log (system-scope, tenantId=0).
 *
 * Backend: GET /api/admin/v1/system/admin/audit-log (SystemAdmin only).
 * Covers system.setting_changed / system.admin_promoted /
 * system.admin_revoked etc. — events emitted by SystemAdmin actions.
 *
 * Cursor-paginated by descending id: the first call should pass no
 * cursor, each subsequent page should pass `afterId =
 * previousResponse.nextCursor` until nextCursor comes back as 0.
 */
export async function listSystemAuditLog(
  params: ListAuditLogParams = {},
): Promise<ListAuditLogResponse> {
  const qs = new URLSearchParams()
  if (params.afterId) qs.append('afterId', String(params.afterId))
  if (params.limit) qs.append('limit', String(params.limit))
  if (params.action) qs.append('action', params.action)
  if (params.outcome) qs.append('outcome', params.outcome)
  if (params.actor) qs.append('actor', params.actor)
  const tail = qs.toString()
  const url = `/api/admin/v1/system/admin/audit-log${tail ? '?' + tail : ''}`
  return (await get(url)) as unknown as ListAuditLogResponse
}

// ---- Runtime queue observability (system-scope) ----

/**
 * QueueStat mirrors types.QueueStat on the backend: a read-only depth
 * snapshot of one asynq queue. `pool` identifies the independent worker pool;
 * `weight` is the queue's scheduling weight within that pool.
 * Counts follow asynq.QueueInfo semantics — `active` is the number of
 * tasks currently being processed (the closest thing to "workers busy"),
 * `pending` is the backlog waiting to be picked up.
 */
export interface QueueStat {
  name: string
  pool: string
  weight: number
  size: number
  pending: number
  active: number
  scheduled: number
  retry: number
  archived: number
  completed: number
  processed: number
  failed: number
  paused: boolean
  latency_ms: number
  memory_usage_bytes: number
}

export type RuntimeWorkerPool = components['schemas']['RuntimeWorkerPool'] & Required<Pick<components['schemas']['RuntimeWorkerPool'], 'active' | 'clusterCapacity' | 'concurrency' | 'instances' | 'name' | 'queueCount' | 'utilization'>>

export type ModelRuntimeStat = components['schemas']['ModelLimiterStat'] & Required<Pick<components['schemas']['ModelLimiterStat'], 'active' | 'limit' | 'modelId' | 'name' | 'waiting'>>

/**
 * Runtime queue dashboard payload. `available` is false in Lite mode
 * (no Redis/asynq) — render an "unavailable in this deployment" state
 * rather than an empty table. Each pool includes both configured per-process
 * concurrency and live cluster capacity/active workers aggregated from asynq
 * server heartbeats.
 */
export type RuntimeQueuesResponse = Omit<components['schemas']['RuntimeQueuesResponse'], 'pools' | 'queues' | 'models'> & {
  pools: RuntimeWorkerPool[]
  queues: QueueStat[]
  models: ModelRuntimeStat[]
} & Required<Pick<components['schemas']['RuntimeQueuesResponse'], 'available' | 'modelLimiterAvailable' | 'parseConcurrency' | 'timestamp' | 'upstreamConcurrency' | 'wikiConcurrency'>>

export type RuntimeTaskState = 'pending' | 'active' | 'scheduled' | 'retry' | 'archived' | 'completed'
export type RuntimeTaskAction = 'cancel' | 'run_now' | 'delete'

export interface RuntimeTask {
  id: string
  queue: string
  type: string
  state: RuntimeTaskState
  allowed_actions: RuntimeTaskAction[]
  last_error?: string
  last_failed_at?: string
  nextProcessAt?: string
  startedAt?: string
  completedAt?: string
  deadline?: string
  enqueuedAt?: string
  retried: number
  maxRetry: number
  isOrphaned?: boolean
  worker?: string
  tenantId?: string
  knowledgeBaseId?: string
  knowledgeId?: string
  taskId?: string
  sourceId?: string
  targetId?: string
  sourceKbId?: string
  targetKbId?: string
  dataSourceId?: string
  syncLogId?: string
  knowledgeCount?: number
}

export type RuntimeTasksResponse = Omit<components['schemas']['RuntimeTasksResponse'], 'tasks'> & {
  tasks: RuntimeTask[]
} & Required<Pick<components['schemas']['RuntimeTasksResponse'], 'available' | 'hasMore' | 'pageSize'>>

/**
 * Fetch the live asynq queue depths + worker-pool concurrency.
 * Backend: GET /api/admin/v1/system/admin/runtime/queues (SystemAdmin only).
 * Returns the object directly — no {data: ...} wrapping (see
 * utils/request.ts interceptor).
 */
export async function getRuntimeQueues(): Promise<RuntimeQueuesResponse> {
  const response = await get('/api/admin/v1/system/admin/runtime/queues')
  return response as unknown as RuntimeQueuesResponse
}

export async function getRuntimeTasks(
  queue: string,
  state: RuntimeTaskState,
  cursor = '',
  pageSize = 20,
): Promise<RuntimeTasksResponse> {
  return get(`/api/admin/v1/system/admin/runtime/queues/${encodeURIComponent(queue)}/tasks`, {
    params: { state, ...(cursor ? { cursor } : {}), pageSize: pageSize },
  })
}

export async function mutateRuntimeTask(
  queue: string,
  taskID: string,
  action: RuntimeTaskAction,
): Promise<void> {
  await post(
    `/api/admin/v1/system/admin/runtime/queues/${encodeURIComponent(queue)}/tasks/${encodeURIComponent(taskID)}/actions/${encodeURIComponent(action)}`,
  )
}

/**
 * Clear every archived (finally-failed) task in one queue in a single call.
 * Only touches the archived dead-letter set — live tasks are never affected.
 * Backend: DELETE /api/admin/v1/system/admin/runtime/queues/{queue}/archived.
 * Returns the object directly (no {data: ...} wrapping, see request.ts).
 */
export async function purgeArchivedRuntimeTasks(
  queue: string,
): Promise<{ success: boolean; deleted: number }> {
  const response = await del(
    `/api/admin/v1/system/admin/runtime/queues/${encodeURIComponent(queue)}/archived`,
  )
  return response as unknown as { success: boolean; deleted: number }
}


// ---- Platform risk control (token budgets per tenant) ----

export type RiskControlConfig = components['schemas']['RiskControlConfigView']
export type RiskControlConfigUpdate = components['schemas']['RiskControlConfigRequest']

export async function getTenantRiskControl(tenantId: string): Promise<RiskControlConfig> {
  return await get(`/api/admin/v1/system/risk-control/tenants/${tenantId}`) as unknown as RiskControlConfig
}

export async function updateTenantRiskControl(
  tenantId: string,
  payload: RiskControlConfigUpdate,
): Promise<RiskControlConfig> {
  return await put(`/api/admin/v1/system/risk-control/tenants/${tenantId}`, payload) as unknown as RiskControlConfig
}
