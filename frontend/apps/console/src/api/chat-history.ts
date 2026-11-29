import { get, put, post, activeTenantId } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

// ChatHistoryConfig represents the chat history KB configuration for a tenant.
// knowledgeBaseId is auto-managed by the backend; frontend only sets other fields.
export type ChatHistoryConfig = Required<Pick<components['schemas']['ChatHistoryKbStatsRespVo'], 'enabled' | 'embeddingModelId'>> & Partial<Pick<components['schemas']['ChatHistoryKbStatsRespVo'], 'knowledgeBaseId'>>

// ChatHistoryKBStats represents statistics about the chat history knowledge base
// 键名＝服务端字段名（§14.9l S2 后为 camelCase）
export type ChatHistoryKBStats = components['schemas']['ChatHistoryKbStatsRespVo'] & Required<Pick<components['schemas']['ChatHistoryKbStatsRespVo'], 'enabled' | 'hasIndexedMessages' | 'indexedMessageCount'>>

// MessageSearchRequest defines search parameters for message search
export type MessageSearchRequest = components['schemas']['SearchMessagesRequest'] & Required<Pick<components['schemas']['SearchMessagesRequest'], 'query'>>

// MessageSearchGroupItem represents a merged Q&A pair in search results
export type MessageSearchGroupItem = components['schemas']['MessageSearchGroupItemVo'] & Required<Pick<components['schemas']['MessageSearchGroupItemVo'], 'answerContent' | 'createdAt' | 'matchType' | 'queryContent' | 'requestId' | 'score' | 'sessionId' | 'sessionTitle'>>

// MessageSearchResult represents the full search result
export type MessageSearchResult = components['schemas']['MessageSearchRespVo'] & Required<Pick<components['schemas']['MessageSearchRespVo'], 'items' | 'total'>>

// Get tenant chat history config via KV API
export async function getTenantChatHistoryConfig(): Promise<{ data: ChatHistoryConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await get(`/api/admin/v1/tenants/kv/chat-history-config`)) as unknown as ChatHistoryConfig
  return { data: resp }
}

// Update tenant chat history config via KV API
export async function updateTenantChatHistoryConfig(config: ChatHistoryConfig): Promise<{ data: ChatHistoryConfig }> {
  // 后端 200 裸配置对象（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await put(`/api/admin/v1/tenants/kv/chat-history-config`, config)) as unknown as ChatHistoryConfig
  return { data: resp }
}

// Get chat history KB statistics
export function getChatHistoryKBStats() {
  return get('/api/admin/v1/messages/chat-history-stats')
}

// Search messages across all sessions (keyword + vector hybrid search)
export function searchMessages(data: MessageSearchRequest) {
  return post('/api/admin/v1/messages/search', data)
}
