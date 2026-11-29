import { del, get, post } from "@ragagent/chat-kit/utils/request.ts";
import type { MentionedItem } from "@ragagent/chat-kit/types/mention.ts";
import type { components } from '@ragagent/api-client'

export type SteerDelivery = 'inject' | 'after'

/** 队列/overlay 项：键名与 steer 端点的响应、请求体一致（camelCase）。 */
export type SteerQueueItem = components['schemas']['SteerQueueItemVo'] & Required<Pick<components['schemas']['SteerQueueItemVo'], 'content' | 'delivery' | 'steerId'>> & {
  delivery: SteerDelivery
  mentionedItems?: MentionedItem[]
  promoting?: boolean
  awaitingIdleSend?: boolean
  pending?: boolean
  failed?: boolean
  expectedAssistantMessageId?: string
  clientId?: string
}

/** 裸资源响应（§2.1，无 {data,success} 信封）。 */
export type SteerMutationResponse = (components['schemas']['SteerPostRespVo'] | components['schemas']['SteerDeleteRespVo']) & {
  status: 'queued' | 'already_injected' | 'new_run' | 'gone' | 'deleted'
}

/**
 * Append a message to a running agent turn.
 * - delivery 'after' (default): waits until the current run exits, then starts a follow-up turn.
 * - delivery 'inject': the running engine injects it at the next round boundary.
 * - 'new_run': no run is live; the caller should fall back to a normal send.
 * Lookup failures (503) reject rather than returning new_run — treating them
 * as idle would start a second turn on top of the one still generating.
 */
export async function steerSession(
  sessionId: string,
  query: string,
  mentionedItems: MentionedItem[] = [],
  delivery: SteerDelivery = 'after',
  expectedAssistantMessageId?: string,
  steerId?: string,
): Promise<SteerMutationResponse> {
  return post(`/api/admin/v1/sessions/${sessionId}/steer`, {
    query,
    expectedAssistantMessageId,
    steerId,
    mentionedItems,
    channel: 'web',
    delivery,
  });
}

/** Flip a queued after-message to inject so the running turn reads it next. */
export async function promoteSteerSession(sessionId: string, steerId: string) {
  return post<SteerMutationResponse>(`/api/admin/v1/sessions/${sessionId}/steer/${steerId}/inject`, {});
}

/** Pending overlay items for the live run. Empty when nothing is generating. */
export async function listSteerSession(sessionId: string) {
  return get<{ assistantMessageId?: string; items: SteerQueueItem[] }>(
    `/api/admin/v1/sessions/${sessionId}/steer`,
  );
}

/** Drop a queued overlay item so it is neither injected nor sent as a follow-up. */
export async function removeSteerSession(sessionId: string, steerId: string) {
  return del<SteerMutationResponse>(`/api/admin/v1/sessions/${sessionId}/steer/${steerId}`);
}
