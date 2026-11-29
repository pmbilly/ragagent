import { get, post } from '../utils/request.ts'
import type { components } from '@ragagent/api-client'

export type MessageSuggestionItem = Omit<components['schemas']['SuggestionItem'], 'category' | 'source'> & {
  category?: 'clarify' | 'deepen' | 'action'
  source: 'model' | 'faq' | 'document' | 'wiki' | string
} & Required<Pick<components['schemas']['SuggestionItem'], 'id' | 'text'>>

export type MessageSuggestionSet = Omit<components['schemas']['MessageSuggestionRespVo'], 'status' | 'questions'> & {
  status: 'generating' | 'ready' | 'suppressed' | 'failed'
  questions: MessageSuggestionItem[]
} & Required<Pick<components['schemas']['MessageSuggestionRespVo'], 'allowRegenerate' | 'assistantMessageId' | 'id' | 'sessionId'>>

/** 裸资源：响应体即建议集（§2.1，无 {data,success} 信封）。 */
export function ensureMessageSuggestions(sessionId: string, messageId: string, regenerate = false) {
  return post<MessageSuggestionSet>(
    `/api/admin/v1/sessions/${sessionId}/messages/${messageId}/suggestions`,
    { regenerate },
  )
}

export function getMessageSuggestions(sessionId: string, messageId: string) {
  return get<MessageSuggestionSet>(
    `/api/admin/v1/sessions/${sessionId}/messages/${messageId}/suggestions`,
  )
}

export function recordMessageSuggestionEvent(
  sessionId: string,
  suggestionSetId: string,
  eventType: 'impression' | 'click' | 'dismiss',
  questionId = '',
) {
  return post(
    `/api/admin/v1/sessions/${sessionId}/suggestion-events`,
    { suggestionSetId, questionId, eventType },
  )
}
