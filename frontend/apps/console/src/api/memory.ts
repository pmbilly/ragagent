import { get, put, post, del, activeTenantId } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

// Kinds mirror internal/types/memory.go. profile and preference make up the
// block injected on every turn; fact and task are pulled in only when the
// current question matches them.
export type MemoryKind = 'profile' | 'preference' | 'fact' | 'task' | 'interest'
export type MemoryStatus = 'active' | 'superseded' | 'archived' | 'pending'
export type MemoryOrigin = 'explicit' | 'extracted' | 'manual'

// Wire format follows docs/knowledge-api-contract-v1.md: JSON field names are
// the Java field names (camelCase), success responses carry no {data, success}
// envelope, list endpoints answer {items, page, pageSize, total}.
export type MemoryItem = Omit<components['schemas']['MemoryItemRespVo'], 'kind' | 'origin' | 'status'> & {
  kind: MemoryKind
  origin: MemoryOrigin
  status: MemoryStatus
} & Required<Pick<components['schemas']['MemoryItemRespVo'], 'content' | 'createdAt' | 'expiresAt' | 'id' | 'importance' | 'invalidAt' | 'lastUsedAt' | 'normalizedKey' | 'replacesId' | 'sourceMessageId' | 'sourceSessionId' | 'subjectId' | 'supersededBy' | 'tenantId' | 'topic' | 'updatedAt' | 'useCount' | 'validFrom'>>

// MemorySettings is already merged server-side, so the UI never has to combine
// a workspace switch with a personal one itself.
export type MemorySettings = components['schemas']['MemorySettings'] & Required<Pick<components['schemas']['MemorySettings'], 'effective' | 'itemCount' | 'maxItems' | 'userEnabled' | 'workspaceEnabled' | 'writeMode'>>

/** Paginated list shape shared by items / topics / documents (§2.1). */
export type MemoryList<T> = Omit<components['schemas']['MemoryListRespVoMemoryItemRespVo'], 'items'> & {
  items: T[]
} & Required<Pick<components['schemas']['MemoryListRespVoMemoryItemRespVo'], 'page' | 'pageSize' | 'total'>>

export interface MemoryConfig {
  enabled: boolean
  writeMode: 'explicit_only' | 'auto'
  extractModelId: string
  maxItems: number
  /** Debounce before distillation runs, in seconds. */
  extractDelaySeconds: number
  /** Floor between two distillation runs for one person, in seconds. */
  extractMinIntervalSeconds: number
  /** Workspace-specific rules appended to the distillation prompt. */
  extractInstructions: string
  /** How many conversations must touch a topic before it becomes an interest. */
  interestThreshold: number
  /** Whether memory may shape retrieval, not only the answer prompt. */
  retrievalConditioning: boolean
  /** Model used to score memory against a question. Blank = lexical matching only. */
  embeddingModelId: string
  /** Whether recall also matches on meaning, not only on wording. */
  vectorRecall: boolean
}

// ---------------------------------------------------------------------------
// Personal memory. Every endpoint operates on the caller's own memory space,
// which the server derives from the request principal, so none of these take
// an owner parameter.
// ---------------------------------------------------------------------------

export function getMemorySettings() {
  return get<MemorySettings>('/api/admin/v1/memory/settings')
}

export function updateMemoryEnabled(enabled: boolean) {
  return put<MemorySettings>('/api/admin/v1/memory/settings', { enabled })
}

export function listMemoryItems(params: { status?: MemoryStatus; limit?: number; offset?: number } = {}) {
  const query = new URLSearchParams()
  if (params.status) query.set('status', params.status)
  if (params.limit != null) query.set('limit', String(params.limit))
  if (params.offset != null) query.set('offset', String(params.offset))
  const suffix = query.toString() ? `?${query.toString()}` : ''
  return get<MemoryList<MemoryItem>>(`/api/admin/v1/memory/items${suffix}`)
}

/** Accept a memory the system inferred, so it starts being used. Returns the confirmed item. */
export function confirmMemoryItem(id: string) {
  return post<MemoryItem>(`/api/admin/v1/memory/items/${id}/confirm`, {})
}

/** Decline an inference (204). The refusal is remembered, so it is not re-proposed. */
export function rejectMemoryItem(id: string) {
  return post<void>(`/api/admin/v1/memory/items/${id}/reject`, {})
}

/** Create a memory by hand (201 + the created item). */
export function createMemoryItem(payload: { kind: MemoryKind; content: string; importance?: number }) {
  return post<MemoryItem>('/api/admin/v1/memory/items', payload)
}

export function updateMemoryItem(id: string, payload: { content: string; importance: number }) {
  return put<MemoryItem>(`/api/admin/v1/memory/items/${encodeURIComponent(id)}`, payload)
}

export function deleteMemoryItem(id: string) {
  return del<void>(`/api/admin/v1/memory/items/${encodeURIComponent(id)}`)
}

/**
 * Clear every memory (204). The count of removed rows is gone with the old
 * envelope — the store is empty afterwards, which is the only thing the UI says.
 */
export function clearMemoryItems() {
  return del<void>('/api/admin/v1/memory/items')
}

export type MemoryExport = Omit<components['schemas']['MemoryExportRespVo'], 'items'> & {
  items: MemoryItem[] | null
} & Required<Pick<components['schemas']['MemoryExportRespVo'], 'total' | 'truncated'>>

export function exportMemoryItems() {
  return get<MemoryExport>('/api/admin/v1/memory/export')
}

/** Why a review changed nothing. `null` when it did change something. */
export type MemoryConsolidationSkip =
  | 'too_few_items'
  | 'no_candidates'
  | 'model_unavailable'
  | 'model_declined'
  | 'too_soon'

export type MemoryConsolidationResult = Omit<components['schemas']['MemoryConsolidationRespVo'], 'skipped'> & {
  skipped: MemoryConsolidationSkip | null
} & Required<Pick<components['schemas']['MemoryConsolidationRespVo'], 'candidates' | 'demoted' | 'expired' | 'merged' | 'reviewed'>>

/** Merge near-duplicates now, without waiting for the daily distillation pass. */
export function consolidateMemory() {
  return post<MemoryConsolidationResult>('/api/admin/v1/memory/consolidate', {})
}

export type MemoryTopic = components['schemas']['MemoryTopicRespVo'] & Required<Pick<components['schemas']['MemoryTopicRespVo'], 'aliases' | 'hits' | 'id' | 'lastSeenAt' | 'threshold' | 'topic'>>

export function listMemoryTopics(params: { limit?: number; offset?: number } = {}) {
  const query = new URLSearchParams()
  if (params.limit != null) query.set('limit', String(params.limit))
  if (params.offset != null) query.set('offset', String(params.offset))
  const suffix = query.toString() ? `?${query.toString()}` : ''
  return get<MemoryList<MemoryTopic>>(`/api/admin/v1/memory/topics${suffix}`)
}

/** Promote a counted topic into a long-term interest without waiting. Returns the new memory. */
export function promoteMemoryTopic(id: string) {
  return post<MemoryItem>(`/api/admin/v1/memory/topics/${encodeURIComponent(id)}/promote`, {})
}

/** Stop tracking a topic (204). The refusal is remembered so it is not auto-promoted later. */
export function deleteMemoryTopic(id: string) {
  return del<void>(`/api/admin/v1/memory/topics/${encodeURIComponent(id)}`)
}

export type MemoryDoc = components['schemas']['MemoryDocRespVo'] & Required<Pick<components['schemas']['MemoryDocRespVo'], 'hits' | 'id' | 'knowledgeBaseId' | 'knowledgeId' | 'lastUsedAt' | 'title'>>

export function listMemoryDocuments(params: { limit?: number; offset?: number } = {}) {
  const query = new URLSearchParams()
  if (params.limit != null) query.set('limit', String(params.limit))
  if (params.offset != null) query.set('offset', String(params.offset))
  const suffix = query.toString() ? `?${query.toString()}` : ''
  return get<MemoryList<MemoryDoc>>(`/api/admin/v1/memory/documents${suffix}`)
}

/** Stop using one document as a personal retrieval signal (204). */
export function deleteMemoryDocument(id: string) {
  return del<void>(`/api/admin/v1/memory/documents/${encodeURIComponent(id)}`)
}

// ---------------------------------------------------------------------------
// Workspace configuration, stored on the tenant like the other KV configs.
// The endpoint answers the bare config object, and its keys are the stored
// jsonb names — camelCase since the M2 (stored-format) re-anchoring.
// ---------------------------------------------------------------------------

export function getTenantMemoryConfig() {
  return get<MemoryConfig>(`/api/admin/v1/tenants/kv/memory-config`)
}

export function updateTenantMemoryConfig(config: MemoryConfig) {
  return put<MemoryConfig>(`/api/admin/v1/tenants/kv/memory-config`, config)
}
