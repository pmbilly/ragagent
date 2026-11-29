import { get, post, put, del } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

// --- Types ---

// 键名＝服务端字段名（§14.9q D1 换锚后的 camelCase）
export type DataSource = Omit<components['schemas']['DataSourceResponse'], 'config' | 'syncMode' | 'status' | 'conflictStrategy' | 'lastSyncCursor' | 'lastSyncResult' | 'deletedAt' | 'latestSyncLog'> & {
  config: DataSourceConfig | null
  syncMode: 'incremental' | 'full'
  status: 'active' | 'paused' | 'error'
  conflictStrategy: 'overwrite' | 'skip'
  lastSyncCursor?: unknown
  lastSyncResult: any
  deletedAt?: string | null
  latestSyncLog?: SyncLog
} & Required<Pick<components['schemas']['DataSourceResponse'], 'createdAt' | 'errorMessage' | 'id' | 'knowledgeBaseId' | 'lastSyncAt' | 'name' | 'syncDeletions' | 'syncLogRetentionDays' | 'syncSchedule' | 'tenantId' | 'totalItemsSynced' | 'type' | 'updatedAt'>>

/** jsonb `config` 的外层包装（内层 settings/credentials 是各 connector 的字段名，原样）。 */
export type DataSourceConfig = Omit<components['schemas']['DataSourceConfigDto'], 'resourceIds' | 'settings' | 'credentials'> & {
  resourceIds: string[] | null
  settings?: Record<string, unknown> | null
  credentials?: Record<string, unknown> | null
} & Required<Pick<components['schemas']['DataSourceConfigDto'], 'type'>>

/**
 * One user-facing failure sample. The backend sends a stable i18n `code`
 * (+ interpolation `params`) so the UI localises it to the viewer's language;
 * `message` is a fallback when no i18n key exists (old logs decode into it).
 */
/** 同步失败样本（服务端 i18n code/params；结果 JSON 为动态叶子）。 */
export type SyncItemError = {
  title: string
  code: string
  params: Record<string, string> | null
  message: string
}

/** 同步结果明细（result 在 schema 中为 JsonNode）。 */
export type SyncResultDetail = {
  total: number
  created: number
  updated: number
  deleted: number
  skipped: number
  failed: number
  deletionFailed: number
  /** Per-item failure samples (capped; null when none); localised in the sync-log drawer. */
  errors: SyncItemError[] | null
  nextCursor?: unknown
}

export type SyncLog = Omit<components['schemas']['SyncLogResponse'], 'status' | 'result'> & {
  status: 'running' | 'success' | 'partial' | 'failed' | 'canceled'
  result: SyncResultDetail | null
} & Required<Pick<components['schemas']['SyncLogResponse'], 'createdAt' | 'dataSourceId' | 'errorMessage' | 'finishedAt' | 'id' | 'itemsCreated' | 'itemsDeleted' | 'itemsFailed' | 'itemsSkipped' | 'itemsTotal' | 'itemsUpdated' | 'startedAt' | 'tenantId' | 'updatedAt'>>

export type ConnectorMeta = components['schemas']['ConnectorMetadata'] & Required<Pick<components['schemas']['ConnectorMetadata'], 'authType' | 'capabilities' | 'description' | 'icon' | 'name' | 'priority' | 'type'>>

export type Resource = Omit<components['schemas']['ResourceResponse'], 'metadata'> & {
  metadata?: Record<string, unknown> | null
} & Required<Pick<components['schemas']['ResourceResponse'], 'description' | 'externalId' | 'name' | 'type' | 'url'>>

// --- API calls ---

export function getConnectorTypes() {
  return get('/api/admin/v1/datasource/types')
}

export function listDataSources(kbId: string) {
  return get(`/api/admin/v1/datasource?kbId=${encodeURIComponent(kbId)}`)
}

export function getDataSource(id: string) {
  return get(`/api/admin/v1/datasource/${id}`)
}

export function createDataSource(data: Partial<DataSource>) {
  return post('/api/admin/v1/datasource', data)
}

export function updateDataSource(id: string, data: Partial<DataSource>) {
  return put(`/api/admin/v1/datasource/${id}`, data)
}

export function deleteDataSource(id: string) {
  return del(`/api/admin/v1/datasource/${id}`)
}

export function validateConnection(id: string) {
  return post(`/api/admin/v1/datasource/${id}/validate`, {})
}

// Validate credentials without persisting (for "Test Connection" during creation)
export function validateCredentials(type: string, credentials: Record<string, any>) {
  return post('/api/admin/v1/datasource/validate-credentials', { type, credentials })
}

// listResources lists selectable resources for a data source. Pass parentId to
// lazily load the direct children of a resource (e.g. expanding a Feishu wiki
// space/node), which avoids traversing the whole tree up front.
export function listResources(id: string, parentId?: string) {
  const query = parentId ? `?parentId=${encodeURIComponent(parentId)}` : ''
  return get(`/api/admin/v1/datasource/${id}/resources${query}`, { timeout: 120000 })
}

// resolveResourceAncestors returns the ExternalIDs of every parent that must be
// expanded to reveal the given (possibly deeply nested) selections in a lazily
// loaded picker. Used when editing a data source to restore an existing selection.
export function resolveResourceAncestors(id: string, resourceIds: string[]) {
  return post(`/api/admin/v1/datasource/${id}/resource-ancestors`, { resourceIds }, { timeout: 120000 })
}

export function triggerSync(id: string) {
  return post(`/api/admin/v1/datasource/${id}/sync`, {})
}

export function pauseDataSource(id: string) {
  return post(`/api/admin/v1/datasource/${id}/pause`, {})
}

export function resumeDataSource(id: string) {
  return post(`/api/admin/v1/datasource/${id}/resume`, {})
}

export function getSyncLogs(id: string, limit = 20, offset = 0) {
  return get(`/api/admin/v1/datasource/${id}/logs?limit=${limit}&offset=${offset}`)
}

// ----------------------------------------------------------------------------
// Data source credential subresource. Unlike the other three resources,
// DataSource exposes a single logical field "credentials" because connector
// auth is a per-connector atomic map. See internal/handler/dto/datasource.go.
// ----------------------------------------------------------------------------

/** 数据源凭据存在性响应（无独立 schema）。 */
export type DataSourceCredentialsResponse = {
  fields: {
    credentials: { configured: boolean }
  }
}

export async function putDataSourceCredentials(
  id: string,
  credentials: Record<string, unknown>,
): Promise<DataSourceCredentialsResponse> {
  // 裸对象（§2.1；§14.9q D1 去掉 data/success 信封）
  return (await put(`/api/admin/v1/datasource/${id}/credentials`, { credentials })) as DataSourceCredentialsResponse
}

export async function deleteDataSourceCredentials(id: string): Promise<void> {
  await del(`/api/admin/v1/datasource/${id}/credentials/credentials`)
}
