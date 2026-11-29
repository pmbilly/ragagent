import { get, post, put, del, postUpload, getDown } from "@ragagent/chat-kit/utils/request.ts";
import type { KnowledgeProcessOverrides } from '@/types/knowledgeProcess.ts';
import type { AuditLog, AuditOutcome, ListAuditLogResponse } from '@/api/tenant/audit-log.ts';

export type KnowledgeBaseActivity = AuditLog;

export interface ListKnowledgeBaseActivityParams {
  afterId?: number;
  limit?: number;
  action?: string;
  outcome?: AuditOutcome;
  actor?: string;
}

export async function listKnowledgeBaseActivity(
  id: string,
  params: ListKnowledgeBaseActivityParams = {},
): Promise<ListAuditLogResponse> {
  const query = new URLSearchParams();
  if (params.afterId) query.set('afterId', String(params.afterId));
  if (params.limit) query.set('limit', String(params.limit));
  if (params.action) query.set('action', params.action);
  if (params.outcome) query.set('outcome', params.outcome);
  if (params.actor) query.set('actor', params.actor);
  const qs = query.toString();
  return (await get(`/api/admin/v1/knowledge-bases/${id}/activity${qs ? `?${qs}` : ''}`)) as unknown as ListAuditLogResponse;
}

// 知识库管理 API（列表、创建、获取、更新、删除、复制）
export function listKnowledgeBases(params?: {
  /**
   * Optional creator filter. Server-side semantics:
   *   - "mine"   → only KBs whose creatorId matches the caller
   *   - "others" → only KBs created by someone else in this tenant
   *   - omitted/"all" → no filter
   * KBs predating the RBAC backfill (creatorId="") never match
   * mine/others — they fall out of both views by design.
   */
  creator?: 'all' | 'mine' | 'others';
}) {
  const query = new URLSearchParams();
  if (params?.creator && params.creator !== 'all') query.set('creator', params.creator);
  const qs = query.toString();
  return get(qs ? `/api/admin/v1/knowledge-bases?${qs}` : '/api/admin/v1/knowledge-bases');
}

// Read-only vector-store binding metadata enriched onto every KB
// response (list, create, get, update, pin). Source carries where the
// binding points; status reports whether that target is currently
// reachable by the server.
//
//   - source 'env'    → KB uses the tenant's env-configured store
//                       (RETRIEVE_DRIVER). id is null and
//                       name is the localized "System default" label;
//                       engineType still reports the underlying engine
//                       (e.g. "postgres").
//   - source 'user'   → KB is bound to a tenant-owned VectorStore.
//                       id / name / engineType are real.
//   - source 'shared' → KB belongs to a different tenant and is
//                       readable via cross-organization sharing. The
//                       server strips id and engineType to avoid
//                       leaking the owner tenant's store inventory;
//                       only this source marker arrives.
//   - status 'unavailable' → the binding cannot be reached right now
//                       (deleted row, registry miss, transient infra
//                       failure). Operators recover via the global
//                       Vector Stores settings page.
export type VectorStoreSource = 'env' | 'user' | 'shared' | 'unavailable';
export type VectorStoreStatus = 'available' | 'unavailable';

export interface KnowledgeBaseStoreView {
  id?: string | null;
  name?: string;
  engineType?: string;
  source?: VectorStoreSource;
  status?: VectorStoreStatus;
}

export function createKnowledgeBase(data: {
  name: string;
  description?: string;
  type?: 'document' | 'faq';
  chunkingConfig?: any;
  embeddingModelId?: string;
  summaryModelId?: string;
  autoTagConfig?: { enabled: boolean; modelId?: string; maxTags?: number; skipIfTagged?: boolean };
  // Opt-in binding to a specific tenant-owned VectorStore. Omit (or
  // send undefined / empty string) to fall back to the env-configured
  // store. Immutable after creation — UpdateKnowledgeBase intentionally
  // does not accept this field.
  vectorStoreId?: string;
  // Concrete tenant-owned storage instance. When omitted, the tenant default
  // backend is bound by the server at creation time.
  storageBackendId?: string;
  vlmConfig?: {
    enabled: boolean;
    modelId?: string;
    descriptionLanguage?: string;
    customInstructions?: string;
  };
  storageProviderConfig?: { provider: string };
  storageConfig?: any; // legacy, kept for backward compat (dual-write)
  asrConfig?: {
    enabled: boolean;
    modelId?: string;
    language?: string;
  };
  extractConfig?: any;
  faqConfig?: { indexMode: string; questionIndexMode?: string };
  wikiConfig?: {
    synthesisModelId?: string;
    maxPagesPerIngest?: number;
    extractionGranularity?: 'focused' | 'standard' | 'exhaustive';
    contentInstructions?: string;
    extractionInstructions?: string;
  };
  indexingStrategy?: {
    vectorEnabled: boolean;
    keywordEnabled: boolean;
    wikiEnabled: boolean;
    graphEnabled: boolean;
  };
}) {
  return post(`/api/admin/v1/knowledge-bases`, data);
}

export function getKnowledgeBaseById(id: string) {
  return get(`/api/admin/v1/knowledge-bases/${id}`);
}

export function updateKnowledgeBase(id: string, data: {
  name: string;
  description?: string;
  config?: {
    chunkingConfig?: any;
    imageProcessingConfig?: any;
    faqConfig?: any;
    wikiConfig?: {
      synthesisModelId?: string;
      maxPagesPerIngest?: number;
      extractionGranularity?: 'focused' | 'standard' | 'exhaustive';
      contentInstructions?: string;
      extractionInstructions?: string;
    };
    autoTagConfig?: { enabled: boolean; modelId?: string; maxTags?: number; skipIfTagged?: boolean };
    indexingStrategy?: {
      vectorEnabled: boolean;
      keywordEnabled: boolean;
      wikiEnabled: boolean;
      graphEnabled: boolean;
    };
  }
}) {
  return put(`/api/admin/v1/knowledge-bases/${id}`, data);
}

export function rebuildKBIndex(kbId: string) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/rebuild-index`, {});
}

export function deleteKnowledgeBase(id: string) {
  return del(`/api/admin/v1/knowledge-bases/${id}`);
}

export function copyKnowledgeBase(data: { sourceId: string; targetId?: string }) {
  // rebuild-04：源库进路径（body 只留 targetId/taskId）
  const { sourceId, ...rest } = data;
  return post(`/api/admin/v1/knowledge-bases/${encodeURIComponent(sourceId)}/copy`, rest);
}

export function duplicateKnowledgeBase(id: string) {
  return post(`/api/admin/v1/knowledge-bases/${id}/duplicate`);
}

// 获取可移动目标知识库列表（同类型、同Embedding模型）
export function listMoveTargets(sourceKbId: string) {
  return get(`/api/admin/v1/knowledge-bases/${sourceKbId}/move-targets`);
}

// 移动知识到其他知识库
export function moveKnowledge(data: {
  knowledgeIds: string[];
  sourceKbId: string;
  targetKbId: string;
  mode: 'reuse_vectors' | 'reparse';
}) {
  return post('/api/admin/v1/knowledge-items/move', data);
}

// 获取知识移动进度
export function getKnowledgeMoveProgress(taskId: string) {
  return get(`/api/admin/v1/knowledge-items/move-tasks/${taskId}`);
}

export function togglePinKnowledgeBase(id: string) {
  return put(`/api/admin/v1/knowledge-bases/${id}/pin`);
}

// 知识文件 API（基于具体知识库）
// data.tagIds: 可选，指定知识所属的多个标签 ID
export function uploadKnowledgeFile(
  kbId: string,
  data: {
    file: File
    tagIds?: string[]
    fileName?: string
    processConfig?: KnowledgeProcessOverrides | string
    [key: string]: any
  } = { file: new File([], '') },
  onProgress?: (progressEvent: any) => void,
) {
  const formData = new FormData();
  Object.keys(data).forEach(key => {
    const value = data[key];
    if (value === undefined) return;
    if (key === 'tagIds' && Array.isArray(value)) {
      formData.append(key, value.join(','));
    } else if (key === 'processConfig' && value && typeof value !== 'string') {
      formData.append(key, JSON.stringify(value));
    } else {
      formData.append(key, value);
    }
  });
  return postUpload(`/api/admin/v1/knowledge-bases/${kbId}/documents`, formData, onProgress);
}

// 从URL创建知识
// data.tagIds: 可选，指定知识所属的多个标签 ID
export function createKnowledgeFromURL(
  kbId: string,
  data: { url: string; enableMultimodel?: boolean; tagIds?: string[]; processConfig?: KnowledgeProcessOverrides },
) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/documents/url`, data);
}

// 手工创建知识
// data.tag_ids: 可选，指定知识所属的标签 ID
export function createManualKnowledge(
  kbId: string,
  data: {
    title: string
    content: string
    status: string
    tagIds?: string[]
    processConfig?: KnowledgeProcessOverrides
  },
) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/documents/manual`, data);
}

export function listKnowledgeFiles(
  kbId: string,
  params: {
    page: number;
    pageSize: number;
    /** 已废弃：后端未实现该过滤（保留仅为不改变调用方签名）。 */
    tag_ids?: string;
    keyword?: string;
    fileType?: string;
    parseStatus?: string;
    /** 已废弃：后端未实现。 */
    source?: string;
    /** 已废弃：后端未实现。 */
    start_time?: string;
    /** 已废弃：后端未实现。 */
    end_time?: string;
    /**
     * Folder to browse. An empty string means the knowledge base root, so the
     * parameter is only sent when it is defined — leaving it out lists every
     * folder (the flat view).
     */
    folderPath?: string;
    /** Include documents stored in sub-folders of folderPath（后端未实现）。 */
    folderRecursive?: boolean;
  },
) {
  const query = new URLSearchParams();
  query.append('page', String(params.page));
  query.append('pageSize', String(params.pageSize));
  if (params.tag_ids) query.append('tag_ids', params.tag_ids);
  if (params.keyword) query.append('keyword', params.keyword);
  if (params.fileType) query.append('fileType', params.fileType);
  if (params.parseStatus) query.append('parseStatus', params.parseStatus);
  if (params.source) query.append('source', params.source);
  if (params.start_time) query.append('start_time', params.start_time);
  if (params.end_time) query.append('end_time', params.end_time);
  if (params.folderPath !== undefined) {
    query.append('folderPath', params.folderPath);
    if (params.folderRecursive) query.append('folderRecursive', 'true');
  }
  const qs = query.toString();
  return get(`/api/admin/v1/knowledge-bases/${kbId}/documents?${qs}`);
}

/** One node of the knowledge base folder tree. */
export interface KnowledgeFolderNode {
  /** Canonical folder path, e.g. "docs/spec". */
  path: string;
  /** Last segment of the path, used as the row label. */
  name: string;
  /** Documents stored directly in this folder. */
  documentCount: number;
  /** Documents in this folder plus every descendant folder. */
  totalCount: number;
  children?: KnowledgeFolderNode[];
}

export interface KnowledgeFolderTree {
  /** Documents that are not part of any uploaded folder. */
  rootDocumentCount: number;
  /** Documents in the whole knowledge base. */
  totalDocumentCount: number;
  folders: KnowledgeFolderNode[];
}

export function listKnowledgeFolders(kbId: string) {
  return get(`/api/admin/v1/knowledge-bases/${kbId}/documents/folders`);
}

/**
 * Re-file documents under `folderPath` ('' = knowledge base top level). Folders
 * are derived from the stored paths, so a path that does not exist yet is
 * created by this call. Only the grouping changes; documents are not re-parsed.
 */
export function moveKnowledgeToFolder(kbId: string, ids: string[], folderPath: string) {
  return post('/api/admin/v1/knowledge-items/folder', {
    kbId: kbId,
    knowledgeIds: ids,
    folderPath: folderPath,
  });
}

/** Rename or move a folder together with everything below it. */
export function renameKnowledgeFolder(kbId: string, from: string, to: string) {
  return put(`/api/admin/v1/knowledge-bases/${kbId}/documents/folders`, { from, to });
}

export function getKnowledgeDetails(id: string) {
  return get(`/api/admin/v1/knowledge-items/${id}`);
}

export function updateManualKnowledge(
  id: string,
  data: { title: string; content: string; status: string; processConfig?: KnowledgeProcessOverrides },
) {
  return put(`/api/admin/v1/knowledge-items/${id}/manual`, data);
}

export function reparseKnowledge(id: string, data?: { processConfig?: KnowledgeProcessOverrides }) {
  return post(`/api/admin/v1/knowledge-items/${id}/reparse`, data);
}

export function cancelKnowledgeParse(id: string) {
  return post(`/api/admin/v1/knowledge-items/${id}/cancel-parse`);
}

export function getKnowledgeSpans(id: string, attempt?: number) {
  const qs = attempt ? `?attempt=${attempt}` : '';
  return get(`/api/admin/v1/knowledge-items/${id}/spans${qs}`);
}

export function delKnowledgeDetails(id: string) {
  return del(`/api/admin/v1/knowledge-items/${id}`);
}

// 批量删除（同一知识库内）。后端会校验所有 id 隶属于 kbId 且具有编辑权限。
export function batchDeleteKnowledge(kbId: string, ids: string[]) {
  return post(`/api/admin/v1/knowledge-items/batch-delete`, { kbId: kbId, ids });
}

export function downKnowledgeDetails(id: string) {
  return getDown(`/api/admin/v1/knowledge-items/${id}/download`);
}

/**
 * 取一个文件的**播放用签名 URL**（`/r/{token}`，12 小时）。
 *
 * <p>视频/音频用它直接给 `<video src>`：支持 Range（边下边播、可拖动），
 * 且 token 在有效期内恒定 → 浏览器缓存可复用，不会每次打开都重下。</p>
 */
export function getSignedFileUrl(kbId: string, filePath: string) {
  // rebuild-04：查询参数移进 body（POST 签名 URL）
  return post<{ url: string; expiresInSeconds: number }>(
    `/api/admin/v1/knowledge-bases/${kbId}/files/signed-url`,
    { filePath },
  );
}

export function previewKnowledgeFile(id: string) {
  return getDown(`/api/admin/v1/knowledge-items/${id}/preview`);
}

/** @param idsQueryString - query string with ids (e.g. ids=xxx&ids=yyy) */
export function batchQueryKnowledge(idsQueryString: string, kbId?: string) {
  let qs = idsQueryString;
  if (kbId) qs += `&kbId=${encodeURIComponent(kbId)}`;
  return get(`/api/admin/v1/knowledge-items/batch?${qs}`);
}

export const KNOWLEDGE_CHUNK_PAGE_SIZE = 25;

export function getKnowledgeDetailsCon(id: string, page: number) {
  return get(`/api/admin/v1/knowledge-items/${id}/chunks?page=${page}&pageSize=${KNOWLEDGE_CHUNK_PAGE_SIZE}`);
}

export interface ChunkEditPayload {
  content?: string;
  enabled?: boolean;
  expectedRevision?: number;
}

// chunk id 全局唯一；knowledgeId 仅保留签名兼容（不参与 URL）
export function updateDocumentChunk(_knowledgeId: string, chunkId: string, data: ChunkEditPayload) {
  return put(`/api/admin/v1/chunks/${chunkId}`, data);
}

export function listChunkRevisions(_knowledgeId: string, chunkId: string) {
  return get(`/api/admin/v1/chunks/${chunkId}/revisions`);
}

export function revertDocumentChunk(_knowledgeId: string, chunkId: string, revision: number, expectedRevision: number) {
  return post(`/api/admin/v1/chunks/${chunkId}/revert`, {
    revision,
    expectedRevision: expectedRevision,
  });
}

export function updateKnowledgeMetadata(knowledgeId: string, customMetadata: Record<string, unknown>) {
  return put(`/api/admin/v1/knowledge-items/${knowledgeId}`, { customMetadata });
}

export function updateKnowledgeSummary(knowledgeId: string, description: string) {
  return put(`/api/admin/v1/knowledge-items/${knowledgeId}`, { description });
}

export function regenerateKnowledgeSummary(knowledgeId: string) {
  return post(`/api/admin/v1/knowledge-items/${knowledgeId}/regenerate-summary`, {});
}

// Get chunk by chunk_id only (new endpoint - to be added to backend)
export function getChunkByIdOnly(chunkId: string) {
  return get(`/api/admin/v1/chunks/${chunkId}`);
}

// Delete a single generated question from a chunk by question ID
export function deleteGeneratedQuestion(chunkId: string, questionId: string) {
  return del(`/api/admin/v1/chunks/${chunkId}/questions`, { questionId });
}

export function upsertGeneratedQuestion(chunkId: string, question: string, questionId?: string) {
  return put(`/api/admin/v1/chunks/${chunkId}/questions`, {
    questionId: questionId || '',
    question,
  });
}

export function regenerateGeneratedQuestions(chunkId: string) {
  return post(`/api/admin/v1/chunks/${chunkId}/questions/regenerate`, {});
}

export function listKnowledgeTags(
  kbId: string,
  params?: { page?: number; pageSize?: number; keyword?: string },
) {
  const query = buildQuery(params);
  return get(`/api/admin/v1/knowledge-bases/${kbId}/tags${query}`);
}

export function createKnowledgeBaseTag(
  kbId: string,
  data: { name: string; color?: string; sortOrder?: number },
) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/tags`, data);
}

export function updateKnowledgeBaseTag(
  kbId: string,
  tagId: string,
  data: { name?: string; color?: string; sortOrder?: number },
) {
  return put(`/api/admin/v1/knowledge-bases/${kbId}/tags/${tagId}`, data);
}

export function deleteKnowledgeBaseTag(kbId: string, tagSeqId: number, params?: { force?: boolean }) {
  const forceQuery = params?.force ? '?force=true' : '';
  return del(`/api/admin/v1/knowledge-bases/${kbId}/tags/${tagSeqId}${forceQuery}`);
}

export function updateKnowledgeTagBatch(data: { updates: Record<string, string[]> }) {
  return put(`/api/admin/v1/knowledge-items/tags`, data);
}

export function updateFAQEntryTagBatch(kbId: string, data: { updates: Record<number, number | null> }) {
  return put(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries/tags`, data);
}

const buildQuery = (params?: Record<string, any>) => {
  if (!params) return '';
  const query = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value === undefined || value === null || value === '') return;
    query.append(key, String(value));
  });
  const queryString = query.toString();
  return queryString ? `?${queryString}` : '';
};

export function listFAQEntries(
  kbId: string,
  params?: {
    page?: number
    pageSize?: number
    tagId?: number
    tagIds?: string
    keyword?: string
    isEnabled?: boolean
  },
) {
  const query = buildQuery(params);
  return get(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries${query}`);
}

export function upsertFAQEntries(kbId: string, data: { entries: any[]; mode: 'append' | 'replace' }) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries`, data);
}

export function createFAQEntry(kbId: string, data: any) {
  // 重复的 faq/entry 路由已并入 faq-entries（同一 handler）
  return post(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries`, data);
}

export function updateFAQEntry(kbId: string, entryId: number, data: any) {
  return put(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries/${entryId}`, data);
}

// Unified batch update API - supports enabled, recommended, tagId
// Supports two modes:
// 1. By entry ID: use byId field
// 2. By Tag: use byTag field to apply the same update to all entries under a tag
export interface FAQEntryFieldsUpdate {
  enabled?: boolean
  recommended?: boolean
  tagId?: number | null
}

export interface FAQEntryFieldsBatchRequest {
  byId?: Record<number, FAQEntryFieldsUpdate>
  byTag?: Record<number, FAQEntryFieldsUpdate>
  excludeIds?: number[]
}

export function updateFAQEntryFieldsBatch(kbId: string, data: FAQEntryFieldsBatchRequest) {
  return put(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries/fields`, data);
}

export function deleteFAQEntries(kbId: string, ids: number[]) {
  return del(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries`, { ids });
}

export function searchFAQEntries(
  kbId: string,
  data: {
    queryText: string
    vectorThreshold?: number
    matchCount?: number
  }
) {
  return post(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries/search`, data);
}

// Export FAQ entries as CSV or JSON file
export async function exportFAQEntries(kbId: string, format: 'csv' | 'json' = 'csv'): Promise<Blob> {
  const suffix = format === 'json' ? '?format=json' : ''
  const response = await getDown(`/api/admin/v1/knowledge-bases/${kbId}/faq-entries/export${suffix}`)
  return response as unknown as Blob
}

// FAQ Import Progress API
export function getFAQImportProgress(kbId: string, taskId: string) {
  // import 进度收进知识库子资源（faq-imports/{taskId}）
  return get(`/api/admin/v1/knowledge-bases/${encodeURIComponent(kbId)}/faq-imports/${encodeURIComponent(taskId)}`);
}

export function updateFAQImportResultDisplayStatus(knowledgeBaseId: string, displayStatus: 'open' | 'close') {
  return put(`/api/admin/v1/knowledge-bases/${knowledgeBaseId}/faq-imports/last-result/display`, {
    displayStatus: displayStatus
  });
}

export function searchKnowledge(
  keyword: string,
  offset = 0,
  limit = 20,
  fileTypes?: string[],
  options?: { recent?: boolean }
) {
  const query = new URLSearchParams();
  if (keyword) {
    query.set('keyword', keyword);
  }
  query.set('offset', String(offset));
  query.set('limit', String(limit));
  if (fileTypes && fileTypes.length > 0) {
    query.set('fileTypes', fileTypes.join(','));
  }
  if (options?.recent) query.set('recent', 'true');
  return get(`/api/admin/v1/knowledge-items/search?${query.toString()}`);
}

export function knowledgeSemanticSearch(data: {
  query: string;
  knowledgeBaseIds?: string[];
  knowledgeIds?: string[];
}) {
  return post('/api/v1/knowledge-search', data);
}

export function batchReparseKnowledge(kbId: string, ids: string[], processConfig?: KnowledgeProcessOverrides) {
  return post(`/api/admin/v1/knowledge-items/batch-reparse`, {
    kbId,
    ids,
  });
}
