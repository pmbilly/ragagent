import { get, post, put, del } from '../../utils/request.ts'
import { resolveEmbedBaseUrl } from '@ragagent/shared-utils/embedBaseUrl'
import type { components } from '@ragagent/api-client'

/**
 * 渠道管理视图（§14.9m E1 后：键名＝服务端实体字段名；响应是**裸对象/裸数组**，
 * 无 {data,success} 信封）。
 *
 * `publishToken` 是唯一的条件键（列表行不带、详情/创建/轮换带）——那是授权边界，
 * 不是 §1.6 说的数据条件键。
 */
export type EmbedChannel = Omit<components['schemas']['EmbedChannelRow'], 'headerTitleMode' | 'authMode' | 'widgetPosition'> & {
  headerTitleMode?: HeaderTitleMode
  authMode?: AuthMode
  widgetPosition?: WidgetPosition
} & Required<Pick<components['schemas']['EmbedChannelRow'], 'agentId' | 'allowedOrigins' | 'createdAt' | 'enabled' | 'id' | 'name' | 'rateLimitPerMinute' | 'tenantId' | 'updatedAt' | 'welcomeMessage'>>

/** 访客公开配置（§14.9m E1：camelCase，且**全部键恒输出**——空集合写成 []）。 */
export type EmbedChannelPublicConfig = Omit<components['schemas']['EmbedPublicConfig'], 'headerTitleMode' | 'authMode' | 'widgetPosition'> & {
  headerTitleMode: HeaderTitleMode | ''
  authMode: AuthMode
  widgetPosition: WidgetPosition | ''
} & Required<Pick<components['schemas']['EmbedPublicConfig'], 'agentAvatar' | 'agentFollowUpQuestionsEnabled' | 'agentId' | 'agentImageUploadEnabled' | 'agentName' | 'agentStarterQuestionsEnabled' | 'agentWebSearchEnabled' | 'allowFileUpload' | 'allowWebSearch' | 'channelId' | 'defaultLocale' | 'displayTitle' | 'knowledgeBaseIds' | 'launcherIcon' | 'name' | 'pageTitle' | 'primaryColor' | 'showSuggestedQuestions' | 'showThinking' | 'welcomeMessage'>>

/** 兑换/预览得到的短时会话令牌（裸对象）。身份断言被拒但按模式降级放行时带 identityRejected。 */
export type EmbedSessionToken = components['schemas']['ExchangeResponse'] & Required<Pick<components['schemas']['ExchangeResponse'], 'expiresIn' | 'sessionToken'>>

/** 访客会话创建回执（201 裸对象）。 */
export type EmbedCreatedSession = components['schemas']['SessionCreatedResponse'] & Required<Pick<components['schemas']['SessionCreatedResponse'], 'id' | 'sig'>>

/** 访客历史会话列表项：列表接口逐条附会话签名（读消息时必须出示）。 */
export type EmbedVisitorSessionSummary = components['schemas']['SessionItem'] & Required<Pick<components['schemas']['SessionItem'], 'id' | 'sig' | 'title' | 'updatedAt'>>

export type EmbedLocaleTag =
  | 'zh-CN'
  | 'zh-HK'
  | 'en-US'
  | 'ru-RU'
  | 'es-ES'
  | 'pt-BR'
  | 'th-TH'
  | ''

export type EmbedChannelStats = components['schemas']['StatsResponse'] & Required<Pick<components['schemas']['StatsResponse'], 'sessionCount'>>

export type HeaderTitleMode = NonNullable<components['schemas']['EmbedChannelRow']['headerTitleMode']> & ('channel' | 'session')

/** 客户登录模式：仅访客 / 访客可升级 / 必须登录。 */
export type AuthMode = NonNullable<components['schemas']['EmbedChannelRow']['authMode']> & ('anonymous' | 'upgradeable' | 'required')
export type WidgetPosition = NonNullable<components['schemas']['EmbedChannelRow']['widgetPosition']> & ('bottom-right' | 'bottom-left' | 'top-right' | 'top-left')

/** Prefix of short-lived embed session tokens minted by the backend. */
export const EMBED_SESSION_TOKEN_PREFIX = 'ems_'

/**
 * localStorage key prefix for persisted embed chat sessions (per channel).
 *
 * <p>改名时需同步 `frontend/embed.html` 里的内联脚本：首屏骨架靠这个键判断该画
 * 「问候屏」还是「对话气泡」（有存量会话 ⇒ 对话气泡，避免加载历史时切换形态）。</p>
 */
export const EMBED_CHAT_SESSION_STORAGE_PREFIX = 'ragagent-embed-session:'

/** localStorage key prefix for anonymous embed visitor ids (per channel). */
export const EMBED_VISITOR_STORAGE_PREFIX = 'ragagent-embed-visitor:'

export function embedVisitorStorageKey(channelId: string): string {
  return `${EMBED_VISITOR_STORAGE_PREFIX}${channelId}`
}

/**
 * 生成符合 UUID v4 格式的随机 ID。
 * 优先使用 crypto.randomUUID()，在不支持的浏览器中回退到 crypto.getRandomValues()，
 * 最终兜底使用 Math.random()。
 */
export function generateUUID(): string {
  // 优先使用原生 API（HTTPS 环境下可用）
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }

  // 回退：使用 crypto.getRandomValues()
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    const buf = new Uint8Array(16)
    crypto.getRandomValues(buf)
    // 设置 UUID v4 标志位
    buf[6] = (buf[6] & 0x0f) | 0x40
    buf[8] = (buf[8] & 0x3f) | 0x80
    const hex = Array.from(buf, (b) => b.toString(16).padStart(2, '0'))
    return [
      hex[0], hex[1], hex[2], hex[3], '-',
      hex[4], hex[5], '-',
      hex[6], hex[7], '-',
      hex[8], hex[9], '-',
      hex[10], hex[11], hex[12], hex[13], hex[14], hex[15],
    ].join('')
  }

  // 最终兜底：Math.random()（随机性较弱，仅保证格式正确）
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0
    const v = c === 'x' ? r : (r & 0x3) | 0x8
    return v.toString(16)
  })
}

/** Stable anonymous id for this browser on the given channel. */
export function getOrCreateEmbedVisitorId(channelId: string): string {
  if (typeof localStorage === 'undefined' || !channelId) {
    return generateUUID()
  }
  const key = embedVisitorStorageKey(channelId)
  try {
    const existing = localStorage.getItem(key)?.trim()
    if (existing) return existing
    const id = generateUUID()
    localStorage.setItem(key, id)
    return id
  } catch {
    return generateUUID()
  }
}

export function embedChatSessionStorageKey(channelId: string): string {
  return `${EMBED_CHAT_SESSION_STORAGE_PREFIX}${channelId}`
}

/**
 * 同步判断该渠道是否存有会话（首屏形态用）。
 *
 * <p>只有"存在性"是本地可知的：会话是否仍有效要靠服务端校验，这里不做。
 * storage 不可用（隐私模式）或没有该键时一律按"无会话"处理 → 欢迎页。</p>
 */
export function hasStoredEmbedSession(channelId: string): boolean {
  if (typeof localStorage === 'undefined' || !channelId) return false
  try {
    return Boolean(localStorage.getItem(embedChatSessionStorageKey(channelId)))
  } catch {
    return false
  }
}

/** Drop a persisted embed chat session so the next load starts fresh. */
export function clearEmbedStoredChatSession(channelId: string): void {
  if (typeof localStorage === 'undefined') return
  try {
    localStorage.removeItem(embedChatSessionStorageKey(channelId))
  } catch {
    // localStorage may be unavailable in private mode.
  }
}

/** Clear a stored chat session when it was created under a different agent binding. */
export function clearEmbedStoredChatSessionIfAgentMismatch(channelId: string, agentId: string): void {
  if (typeof localStorage === 'undefined' || !channelId || !agentId) return
  try {
    const raw = localStorage.getItem(embedChatSessionStorageKey(channelId))
    if (!raw) return
    const parsed = JSON.parse(raw) as { agentId?: string }
    if (parsed?.agentId && parsed.agentId !== agentId) {
      localStorage.removeItem(embedChatSessionStorageKey(channelId))
    }
  } catch {
    // Malformed entry — remove so bootstrap can recover.
    localStorage.removeItem(embedChatSessionStorageKey(channelId))
  }
}

/** Whether a token is already a short-lived session token (secure mode). */
export function isEmbedSessionToken(token: string): boolean {
  return typeof token === 'string' && token.trim().startsWith(EMBED_SESSION_TOKEN_PREFIX)
}

export async function listEmbedChannels(agentId: string) {
  return get<EmbedChannel[]>(`/api/admin/v1/agents/${agentId}/embed-channels`)
}

export async function listAllEmbedChannels() {
  return get<EmbedChannel[]>('/api/admin/v1/embed-channels')
}

export async function createEmbedChannel(agentId: string, data: Partial<EmbedChannel>) {
  return post<EmbedChannel>(`/api/admin/v1/agents/${agentId}/embed-channels`, data)
}

export async function getEmbedChannel(channelId: string) {
  return get<EmbedChannel>(`/api/admin/v1/embed-channels/${channelId}`)
}

export async function updateEmbedChannel(channelId: string, data: Partial<EmbedChannel>) {
  return put<EmbedChannel>(`/api/admin/v1/embed-channels/${channelId}`, data)
}

export async function deleteEmbedChannel(channelId: string) {
  return del(`/api/admin/v1/embed-channels/${channelId}`)
}

export async function rotateEmbedToken(channelId: string) {
  return post<EmbedChannel>(`/api/admin/v1/embed-channels/${channelId}/rotate-token`, {})
}

/**
 * 轮换宿主 SSO 签名密钥：明文只在本次响应出现（列表/详情/回显之外的响应永不含密钥）。
 * `graceSeconds` 可选：0 = 不保留旧密钥（立即切断），缺省 24 小时过渡。
 */
export async function rotateSsoSecret(channelId: string, graceSeconds?: number) {
  return post<{ ssoSecret: string; droppedPrevious?: boolean }>(
    `/api/admin/v1/embed-channels/${channelId}/rotate-sso-secret`,
    graceSeconds === undefined ? {} : { graceSeconds },
  )
}

/** 回显宿主 SSO 签名密钥（仅 ADMIN；未配置时 404；每次回显服务端写审计）。 */
export async function revealSsoSecret(channelId: string) {
  return post<{ ssoSecret: string }>(
    `/api/admin/v1/embed-channels/${channelId}/reveal-sso-secret`,
    {},
  )
}

/** 立即吊销上一 SSO 密钥（密钥泄露等场景要立即切断访问）。 */
export async function revokeSsoSecretPrev(channelId: string) {
  return post<{ revoked: boolean }>(`/api/admin/v1/embed-channels/${channelId}/revoke-sso-secret-prev`, {})
}

/** Short-lived session token for management UI preview (Sa-Token session auth, no publish token needed). */
export async function getEmbedChannelStats(channelId: string) {
  return get<EmbedChannelStats>(
    `/api/admin/v1/embed-channels/${channelId}/stats`,
  )
}

export async function issueEmbedPreviewSession(channelId: string) {
  return post<EmbedSessionToken>(
    `/api/admin/v1/embed-channels/${channelId}/preview-session`,
    {},
  )
}

export type SuggestedQuestion = Omit<components['schemas']['SuggestedQuestion'], 'source'> & {
  source?: string
} & Required<Pick<components['schemas']['SuggestedQuestion'], 'question'>>

export type EmbedMessageSuggestionItem = Omit<components['schemas']['SuggestionItem'], 'category'> & {
  category?: string
} & Required<Pick<components['schemas']['SuggestionItem'], 'id' | 'source' | 'text'>>

/** 建议集（schema EmbedSuggestionResult 为空对象，保留前端精确视图）。 */
export type EmbedMessageSuggestionSet = {
  id: string
  status: 'generating' | 'ready' | 'suppressed' | 'failed'
  allowRegenerate: boolean
  questions: EmbedMessageSuggestionItem[]
}

export async function getEmbedChunkById(channelId: string, token: string, chunkId: string) {
  // 裸 Chunk（§2.1；调用方只取 content）
  return get<{ content?: string }>(
    `/api/v1/embed/${channelId}/chunks/${chunkId}`,
    { headers: { Authorization: `Embed ${token}` } },
  )
}

export async function getEmbedSuggestedQuestions(channelId: string, token: string, limit?: number) {
  // Omit limit to let the channel agent's configured starter count apply.
  const qs = typeof limit === 'number' && limit > 0 ? `?limit=${limit}` : ''
  return get<{ questions: SuggestedQuestion[] }>(
    `/api/v1/embed/${channelId}/suggested-questions${qs}`,
    { headers: { Authorization: `Embed ${token}` } },
  )
}

export async function ensureEmbedMessageSuggestions(
  channelId: string,
  token: string,
  sessionId: string,
  messageId: string,
  sessionSig: string,
  visitorId: string,
  regenerate = false,
) {
  // 裸资源：embed 的 suggest 端点委托同一个 MessageSuggestionController，响应体即建议集
  return post<EmbedMessageSuggestionSet>(
    `/api/v1/embed/${channelId}/sessions/${sessionId}/messages/${messageId}/suggestions`,
    { regenerate },
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function getEmbedMessageSuggestions(
  channelId: string,
  token: string,
  sessionId: string,
  messageId: string,
  sessionSig: string,
  visitorId: string,
) {
  return get<EmbedMessageSuggestionSet>(
    `/api/v1/embed/${channelId}/sessions/${sessionId}/messages/${messageId}/suggestions`,
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function recordEmbedMessageSuggestionEvent(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  suggestionSetId: string,
  eventType: 'impression' | 'click' | 'dismiss',
  questionId = '',
) {
  return post(
    `/api/v1/embed/${channelId}/sessions/${sessionId}/suggestion-events`,
    { suggestionSetId, questionId, eventType },
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function getEmbedConfig(channelId: string, token: string) {
  return get<EmbedChannelPublicConfig>(
    `/api/v1/embed/${channelId}/config`,
    { headers: { Authorization: `Embed ${token}` } },
  )
}

export async function createEmbedSession(channelId: string, token: string, visitorId?: string) {
  const headers: Record<string, string> = { Authorization: `Embed ${token}` }
  const visitor = visitorId?.trim()
  // 访客 id 随创建落库，供"历史会话列表"按访客聚合。
  if (visitor) headers['X-Embed-Visitor'] = visitor
  return post<EmbedCreatedSession>(
    `/api/v1/embed/${channelId}/sessions`,
    {},
    { headers },
  )
}

/**
 * 本访客在本渠道的历史会话：只含说过话的会话，按最后活动倒序（后端上限 50 条）。
 * 逐条附会话签名——读消息时必须出示。
 */
export async function listEmbedVisitorSessions(
  channelId: string,
  token: string,
  visitorId: string,
): Promise<EmbedVisitorSessionSummary[]> {
  const data = await get<{ sessions?: EmbedVisitorSessionSummary[] }>(
    `/api/v1/embed/${channelId}/sessions`,
    { headers: { Authorization: `Embed ${token}`, 'X-Embed-Visitor': visitorId } },
  )
  return Array.isArray(data?.sessions) ? data.sessions : []
}

/** 删除本访客在本渠道的一个历史会话（后端只允许删自己名下的，软删）。 */
export async function deleteEmbedVisitorSession(
  channelId: string,
  sessionId: string,
  token: string,
  visitorId: string,
): Promise<void> {
  await del(`/api/v1/embed/${channelId}/sessions/${sessionId}`, undefined, {
    headers: { Authorization: `Embed ${token}`, 'X-Embed-Visitor': visitorId },
  })
}

export async function exchangeEmbedSession(channelId: string, publishToken: string) {
  return post<EmbedSessionToken>(
    `/api/v1/embed/${channelId}/exchange`,
    {},
    { headers: { Authorization: `Embed ${publishToken}` } },
  )
}

/** 当前访问者身份：customerId 为空表示匿名（挂件据此判断显示登录入口还是聊天）。 */
export type EmbedViewer = components['schemas']['ViewerResponse'] & Required<Pick<components['schemas']['ViewerResponse'], 'avatar' | 'customerId' | 'displayName'>>

export async function getEmbedViewer(channelId: string, token: string) {
  return get<EmbedViewer>(
    `/api/v1/embed/${channelId}/viewer`,
    { headers: { Authorization: `Embed ${token}` } },
  )
}

/** 登录改归：把该访客在本渠道的历史会话全部改到客户名下（幂等）。 */
export async function claimEmbedSessions(channelId: string, token: string, visitorId: string) {
  const headers: Record<string, string> = {
    Authorization: `Embed ${token}`,
    'X-Embed-Visitor': visitorId,
  }
  return post<{ claimed: number }>(
    `/api/v1/embed/${channelId}/sessions/claim`,
    {},
    { headers },
  )
}

export async function stopEmbedSession(
  channelId: string,
  token: string,
  sessionId: string,
  messageId: string,
  sessionSig: string,
) {
  const headers: Record<string, string> = {
    Authorization: `Embed ${token}`,
    'X-Embed-Session': sessionSig,
  }
  return post(`/api/v1/embed/${channelId}/sessions/${sessionId}/stop`, { messageId }, { headers })
}

function embedSessionHeaders(token: string, sessionSig: string, visitorId?: string): Record<string, string> {
  const headers: Record<string, string> = {
    Authorization: `Embed ${token}`,
    'X-Embed-Session': sessionSig,
  }
  const visitor = visitorId?.trim()
  if (visitor) headers['X-Embed-Visitor'] = visitor
  return headers
}

export async function resolveEmbedMCPOAuth(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  pendingId: string,
  body: { serviceId: string; decision?: 'authorize' | 'cancel' },
): Promise<void> {
  await post(
    `/api/v1/embed/${channelId}/sessions/${encodeURIComponent(sessionId)}/mcp-oauth-resolutions/${encodeURIComponent(pendingId)}`,
    body,
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function cancelEmbedMCPOAuth(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  pendingId: string,
): Promise<void> {
  await post(
    `/api/v1/embed/${channelId}/sessions/${encodeURIComponent(sessionId)}/mcp-oauth-resolutions/${encodeURIComponent(pendingId)}/cancel`,
    {},
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function getEmbedMCPOAuthAuthorizeURL(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  serviceId: string,
  body: { redirectUri: string; frontendRedirect?: string },
): Promise<{ authorizationUrl: string; authorizationAttempt: string }> {
  const response: any = await post(
    `/api/v1/embed/${channelId}/sessions/${encodeURIComponent(sessionId)}/mcp-services/${encodeURIComponent(serviceId)}/oauth/authorize-url`,
    body,
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
  // 裸对象（§14.9n M4：委托 McpOAuthController）
  const data: any = response ?? {}
  return {
    authorizationUrl: data?.authorizationUrl ?? '',
    authorizationAttempt: data?.authorizationAttempt ?? '',
  }
}

export async function getEmbedMCPOAuthStatus(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  serviceId: string,
  authorizationAttempt?: string,
): Promise<boolean> {
  const query = authorizationAttempt
    ? `?authorizationAttempt=${encodeURIComponent(authorizationAttempt)}`
    : ''
  const response: any = await get(
    `/api/v1/embed/${channelId}/sessions/${encodeURIComponent(sessionId)}/mcp-services/${encodeURIComponent(serviceId)}/oauth/status${query}`,
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
  return Boolean(response?.authorized)
}

export async function resolveEmbedToolApproval(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  pendingId: string,
  body: { decision: 'approve' | 'reject'; modifiedArgs?: Record<string, unknown>; reason?: string },
): Promise<void> {
  await post(
    `/api/v1/embed/${channelId}/sessions/${encodeURIComponent(sessionId)}/tool-approvals/${encodeURIComponent(pendingId)}`,
    body,
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  )
}

export async function getEmbedMessageList(
  channelId: string,
  token: string,
  sessionId: string,
  limit: number,
  beforeTime?: string,
  sig?: string,
  visitorId?: string,
) {
  const params = new URLSearchParams({ limit: String(limit) })
  if (beforeTime) {
    params.set('before_time', beforeTime)
  }
  const headers: Record<string, string> = { Authorization: `Embed ${token}` }
  // Signed session handle — sent as a header so it never lands in URL/access logs.
  if (sig) headers['X-Embed-Session'] = sig
  // 访客 id：有访客归属的会话必须出示同一访客（服务端会话归属校验）。
  const visitor = visitorId?.trim()
  if (visitor) headers['X-Embed-Visitor'] = visitor
  // 裸数组：embed 的 load 委托 MessageController（§2.1）
  return get<unknown[]>(
    `/api/v1/embed/${channelId}/messages/${sessionId}/load?${params.toString()}`,
    { headers },
  )
}

const EMBED_MSG_SOURCE = 'ragagent-embed'
const EMBED_HOST_SOURCE = 'ragagent-host'

// The exact parent origin, learned from the first trusted host message
// (trust-on-first-use). Once known, every inbound/outbound message is pinned to
// it so conversation content is never broadcast to an unexpected window.
let verifiedParentOrigin = ''

function referrerParentOrigin(): string {
  if (window.parent === window) return ''
  try {
    if (document.referrer) {
      const origin = new URL(document.referrer).origin
      // A reload of the iframe itself (dev HMR reconnect, the embed's retry
      // button) sets the referrer to our own URL: that is not the host, so
      // ignore it and learn the parent from the first host message instead.
      if (origin !== window.location.origin) return origin
    }
  } catch {
    // ignore malformed referrer
  }
  return ''
}

/** Outbound target hint: verified handshake first, then referrer. */
function knownParentOrigin(): string {
  return verifiedParentOrigin || referrerParentOrigin()
}

function isTrustedParentMessage(event: MessageEvent): boolean {
  if (window.parent === window) return false
  if (event.source !== window.parent) return false
  if (!event.data || event.data.source !== EMBED_HOST_SOURCE) return false
  if (typeof event.origin !== 'string' || event.origin === 'null') return false
  // The referrer is only an outbound targeting hint, never an inbound trust
  // input: after a self-reload it points at our own origin, and treating it as
  // the host would reject every token the real host sends (the widget then
  // stays on its skeleton forever).
  if (verifiedParentOrigin) return event.origin === verifiedParentOrigin
  // First trusted message from the parent window: pin its origin.
  verifiedParentOrigin = event.origin
  return true
}

/**
 * Post a message to the host page.
 * `sensitive` payloads (conversation content) are dropped when the parent
 * origin is unknown rather than broadcast to '*'. Non-sensitive handshake
 * messages (bootstrap_request/ready) may fall back to '*' so token handoff can
 * still bootstrap when the referrer is stripped.
 */
function postToParent(payload: Record<string, unknown>, opts?: { sensitive?: boolean }) {
  if (window.parent === window) return
  const target = knownParentOrigin()
  if (!target) {
    if (opts?.sensitive) return
    window.parent.postMessage({ source: EMBED_MSG_SOURCE, ...payload }, '*')
    return
  }
  window.parent.postMessage({ source: EMBED_MSG_SOURCE, ...payload }, target)
}

/** Notify the parent page that the embed widget is ready. */
export function postEmbedReady(channelId: string) {
  postToParent({ type: 'ready', channel_id: channelId })
}

/** Request a publish token from the parent host page. */
export function postEmbedBootstrapRequest(channelId: string) {
  postToParent({ type: 'bootstrap_request', channel_id: channelId })
}

/** Notify the parent page when a user message is sent. */
export function postEmbedMessageSent(channelId: string, sessionId: string, query: string) {
  postToParent(
    {
      type: 'message_sent',
      channel_id: channelId,
      session_id: sessionId,
      query,
    },
    { sensitive: true },
  )
}

/** Relay a chat event to the channel webhook (server-side, best-effort). */
export function relayEmbedWebhookEvent(
  channelId: string,
  token: string,
  sessionId: string,
  sessionSig: string,
  visitorId: string,
  body: { type: 'message_sent' | 'message_received'; query?: string; content?: string },
) {
  void post(
    `/api/v1/embed/${channelId}/sessions/${sessionId}/events`,
    { type: body.type, sessionId, query: body.query, content: body.content },
    { headers: embedSessionHeaders(token, sessionSig, visitorId) },
  ).catch(() => {
    // Webhook relay must not block chat.
  })
}

/** Notify the parent page when an assistant reply completes. */
export function postEmbedMessageReceived(channelId: string, sessionId: string, content: string) {
  postToParent(
    {
      type: 'message_received',
      channel_id: channelId,
      session_id: sessionId,
      content,
    },
    { sensitive: true },
  )
}

export function parseEmbedTokenFromLocation(): string {
  const queryToken = new URLSearchParams(window.location.search).get('token')
  if (queryToken) return queryToken

  const hash = window.location.hash.startsWith('#') ? window.location.hash.slice(1) : ''
  if (!hash) return ''
  return new URLSearchParams(hash).get('token') || ''
}

export function buildEmbedURL(
  channelId: string,
  token?: string,
  opts?: { locale?: string; refreshKey?: number; baseUrl?: string },
) {
  const base = safeBaseUrl(opts?.baseUrl) || resolveEmbedBaseUrl()
  let path = `${base}/embed/${encodeURIComponent(channelId)}`
  const params = new URLSearchParams()
  if (opts?.locale?.trim()) params.set('locale', opts.locale.trim())
  if (opts?.refreshKey) params.set('r', String(opts.refreshKey))
  const qs = params.toString()
  if (qs) path += `?${qs}`
  if (token) path += `#token=${encodeURIComponent(token)}`
  return path
}

/** Escape a value for safe interpolation inside an HTML double-quoted attribute. */
function escapeHtmlAttr(value: string): string {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
}

/** Validate that a base URL is a well-formed http(s) origin; fall back otherwise. */
function safeBaseUrl(raw?: string): string {
  const fallback = window.location.origin
  if (!raw) return fallback
  try {
    const u = new URL(raw, window.location.href)
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return fallback
    return u.origin
  } catch {
    return fallback
  }
}

export function buildEmbedSnippet(channelId: string, token?: string) {
  // A bare iframe has no token-handoff host, so the snippet must carry the
  // publish token in the URL hash, otherwise the embed page cannot bootstrap.
  const url = escapeHtmlAttr(buildEmbedURL(channelId, token))
  // 默认撑满父容器：宿主把 iframe 放进自己的卡片/抽屉里时不必再改样式。
  // height:100% 依赖父容器高度，片段里带一句说明，避免宿主直接贴进 body 后塌成 150px。
  return `<iframe src="${url}" style="width:100%;height:100%;border:none;" allow="clipboard-write"></iframe>`
}

export function buildWidgetSnippet(
  channelId: string,
  token: string,
  opts?: { primaryColor?: string; title?: string; position?: WidgetPosition; baseUrl?: string },
) {
  const base = safeBaseUrl(opts?.baseUrl)
  const position = opts?.position || 'bottom-right'
  const attrs = [
    `src="${escapeHtmlAttr(`${base}/ragagent-widget.js`)}"`,
    `data-channel="${escapeHtmlAttr(channelId)}"`,
    `data-token="${escapeHtmlAttr(token)}"`,
    `data-position="${escapeHtmlAttr(position)}"`,
  ]
  if (opts?.primaryColor) attrs.push(`data-primary-color="${escapeHtmlAttr(opts.primaryColor)}"`)
  if (opts?.title) attrs.push(`data-title="${escapeHtmlAttr(opts.title)}"`)
  // Cross-origin embed: add data-sandbox="true" when using a dedicated embed subdomain.
  return `<script ${attrs.join('\n        ')}></script>`
}

/** Default placeholder for the integrator's own token-minting endpoint. */
export const SECURE_TOKEN_ENDPOINT_PLACEHOLDER = 'https://your-backend.example.com/ragagent/embed-token'

/**
 * Secure-mode widget snippet: the page references an endpoint on the
 * integrator's own backend (data-token-endpoint) instead of carrying the
 * publish token. The publish token never reaches the browser.
 */
export function buildSecureWidgetSnippet(
  channelId: string,
  opts?: { primaryColor?: string; title?: string; position?: WidgetPosition; baseUrl?: string; tokenEndpoint?: string },
) {
  const base = safeBaseUrl(opts?.baseUrl)
  const position = opts?.position || 'bottom-right'
  const endpoint = opts?.tokenEndpoint || SECURE_TOKEN_ENDPOINT_PLACEHOLDER
  const attrs = [
    `src="${escapeHtmlAttr(`${base}/ragagent-widget.js`)}"`,
    `data-channel="${escapeHtmlAttr(channelId)}"`,
    `data-token-endpoint="${escapeHtmlAttr(endpoint)}"`,
    `data-position="${escapeHtmlAttr(position)}"`,
  ]
  if (opts?.primaryColor) attrs.push(`data-primary-color="${escapeHtmlAttr(opts.primaryColor)}"`)
  if (opts?.title) attrs.push(`data-title="${escapeHtmlAttr(opts.title)}"`)
  return `<script ${attrs.join('\n        ')}></script>`
}

/**
 * Secure inline-iframe snippet: the host embeds their own iframe and hands the loader
 * a data-iframe selector; the loader only fetches/refreshes tokens and posts them in.
 * This is the identity-mode layout for hosts that need an inline panel.
 */
export function buildSecureIframeSnippet(
  channelId: string,
  opts?: { baseUrl?: string; tokenEndpoint?: string; height?: number },
) {
  const base = safeBaseUrl(opts?.baseUrl)
  const endpoint = opts?.tokenEndpoint || SECURE_TOKEN_ENDPOINT_PLACEHOLDER
  const height = opts?.height ?? 640
  return [
    `<iframe id="ragagent-chat" src="${escapeHtmlAttr(`${base}/embed/${encodeURIComponent(channelId)}`)}"`,
    `        style="width:100%;height:${height}px;border:0" allow="clipboard-write"></iframe>`,
    `<script src="${escapeHtmlAttr(`${base}/ragagent-widget.js`)}"`,
    `        data-iframe="#ragagent-chat" data-channel="${escapeHtmlAttr(channelId)}"`,
    `        data-token-endpoint="${escapeHtmlAttr(endpoint)}"></script>`,
  ].join('\n')
}

/**
 * Server-side reference (Node/Express) for the token-minting endpoint that
 * secure mode points at. The publish token stays on the server; the endpoint
 * exchanges it for a short-lived session token and returns that to the page.
 */
export function buildSecureServerNodeExample(channelId: string, opts?: { baseUrl?: string }) {
  const base = safeBaseUrl(opts?.baseUrl)
  const exchangeUrl = `${base}/api/v1/embed/${channelId}/exchange`
  return [
    `// Node/Express — 渠道密钥与 SSO 密钥只放服务端环境变量；页面永远拿不到长期凭据。`,
    `// AUTH_MODE 与渠道后台的「登录模式」一致：anonymous / upgradeable / required。`,
    `const crypto = require('node:crypto')`,
    `const { SignJWT } = require('jose') // npm i jose`,
    ``,
    `const CHANNEL_ID = '${channelId}'`,
    `const RAGAGENT_BASE = '${base}'`,
    `const PUBLISH_TOKEN = process.env.RAGAGENT_PUBLISH_TOKEN`,
    `const SSO_SECRET = process.env.RAGAGENT_SSO_SECRET // 控制台「SSO 签名密钥」回显的原文`,
    `const AUTH_MODE = process.env.RAGAGENT_AUTH_MODE || 'anonymous'`,
    `const SITE_ORIGIN = 'https://your-site.example.com' // 须在渠道「域名白名单」里`,
    ``,
    `// 身份断言（标准 JWS / HS256，寿命 ≤ 5 分钟）：aud=渠道 id，sub=你域内稳定用户 id。`,
    `// 密钥字节 = 控制台密钥串按 UTF-8 原样取字节（不要 base64 解码）。`,
    `async function customerToken(user) {`,
    `  return new SignJWT({ name: user.displayName, picture: user.avatarUrl })`,
    `    .setProtectedHeader({ alg: 'HS256', typ: 'JWT' })`,
    `    .setAudience(CHANNEL_ID)`,
    `    .setSubject(String(user.id))`,
    `    .setIssuedAt()`,
    `    .setExpirationTime('5m')`,
    `    .sign(new TextEncoder().encode(SSO_SECRET))`,
    `}`,
    ``,
    `app.get('/api/embed-token', authMiddleware, async (req, res) => {`,
    `  // authMiddleware = 你站点已有的登录态中间件；req.user 来自它，不接受请求参数。`,
    `  res.set('Cache-Control', 'no-store')`,
    `  if (!req.user && AUTH_MODE === 'required') return res.status(401).json({ error: 'sign in required' })`,
    `  try {`,
    `    const body = req.user ? { customerToken: await customerToken(req.user) } : {}`,
    `    const r = await fetch(\`\${RAGAGENT_BASE}/api/v1/embed/\${CHANNEL_ID}/exchange\`, {`,
    `      method: 'POST',`,
    `      headers: {`,
    `        Authorization: 'Embed ' + PUBLISH_TOKEN,`,
    `        Origin: SITE_ORIGIN,`,
    `        'Content-Type': 'application/json',`,
    `      },`,
    `      body: JSON.stringify(body),`,
    `      signal: AbortSignal.timeout(5000),`,
    `    })`,
    `    if (!r.ok) return res.status(502).json({ error: 'mint failed', upstream: r.status })`,
    `    const { sessionToken, expiresIn, identityRejected } = await r.json()`,
    `    // identityRejected 非空 = 身份断言被拒但按模式降级为匿名 —— 多为签名配错，查控制台密钥。`,
    `    if (identityRejected) console.warn('identity rejected:', identityRejected)`,
    `    res.json({ token: sessionToken, expiresIn })`,
    `  } catch {`,
    `    res.status(502).json({ error: 'mint failed' })`,
    `  }`,
    `})`,
  ].join('\n')
}

/**
 * 宿主页面（前端）接入示例：装载器 script + 登录/登出联动。
 * 与后端取令牌端点示例（buildSecureServerNodeExample / Go）配对使用——
 * 身份模式下宿主页面必须处理 login_requested，并在登录/登出时调用
 * refreshIdentity() / logout()。
 */
export function buildSecureHostPageExample(channelId: string, opts?: { baseUrl?: string }) {
  return [
    `<script>`,
    `  // 身份模式（required）：未登录访客在挂件里点「去登录」时会触发——`,
    `  // 宿主在这里打开自己的登录界面。`,
    `  window.RagAgent.on('login_requested', () => {`,
    `    location.href = '/login?redirect=' + encodeURIComponent(location.pathname);`,
    `  });`,
    ``,
    `  // 登录成功后（你的登录流程完成时）：让挂件换发带身份的票`,
    `  // RagAgent.refreshIdentity();`,
    ``,
    `  // 登出后：清掉挂件里的会话与身份`,
    `  // RagAgent.logout();`,
    ``,
    `  // 可选事件`,
    `  window.RagAgent.on('ready', () => console.log('widget ready'));`,
    `  window.RagAgent.on('message_sent', (e) => console.log('sent', e.sessionId));`,
    `  window.RagAgent.on('message_received', (e) => console.log('received', e.sessionId));`,
    `</script>`,
  ].join('\n')
}

export function buildSecureServerJavaExample(channelId: string, opts?: { baseUrl?: string }) {
  const base = safeBaseUrl(opts?.baseUrl)
  return [
    `// Spring Boot — 渠道密钥与 SSO 密钥只放服务端配置；页面永远拿不到长期凭据。`,
    `// 身份断言可用任一 HS256 JWS 库签发；RagAgent 侧按 framework.jsonbind.Hs256Jws 校验。`,
    `@RestController`,
    `public class EmbedTokenController {`,
    ``,
    `    @Value("\${ragagent.channel-id}")    private String channelId;   // 渠道 id`,
    `    @Value("\${ragagent.base-url}")      private String baseUrl;     // 如 https://ragagent.example.com`,
    `    @Value("\${ragagent.publish-token}") private String publishToken;`,
    `    @Value("\${ragagent.sso-secret}")    private String ssoSecret;   // 控制台「SSO 签名密钥」原文`,
    ``,
    `    // 身份断言（标准 JWS / HS256，寿命 ≤ 5 分钟）：aud=渠道 id，sub=你域内用户 id。`,
    `    // 密钥字节 = 控制台密钥串按 UTF-8 原样取字节（不要 base64 解码）。`,
    `    private String customerToken(User user) {`,
    `        Instant now = Instant.now();`,
    `        return Jwts.builder()`,
    `                .audience().add(channelId).and()`,
    `                .subject(user.getId())`,
    `                .claim("name", user.getDisplayName())`,
    `                .issuedAt(Date.from(now))`,
    `                .expiration(Date.from(now.plusSeconds(300)))`,
    `                .signWith(Keys.hmacShaKeyFor(ssoSecret.getBytes(StandardCharsets.UTF_8)))`,
    `                .compact();`,
    `    }`,
    ``,
    `    @GetMapping("/api/embed-token")`,
    `    public ResponseEntity<Map<String, Object>> embedToken(Authentication auth) {`,
    `        // auth = 你站点的登录态（Spring Security）；身份只取自它，不接受请求参数。`,
    `        // required 模式下未登录 → 401；其余模式未登录 → 匿名票。`,
    `        if (auth == null && AUTH_MODE.equals("required")) {`,
    `            return ResponseEntity.status(401).body(Map.of("error", "sign in required"));`,
    `        }`,
    `        try {`,
    `            HttpHeaders headers = new HttpHeaders();`,
    `            headers.set("Origin", "https://your-site.example.com"); // 须在渠道「域名白名单」里`,
    `            headers.setContentType(MediaType.APPLICATION_JSON);`,
    `            Map<String, Object> body = auth == null ? Map.of()`,
    `                    : Map.of("customerToken", customerToken(currentUser(auth)));`,
    `            Map<String, Object> data = rest.exchange(`,
    `                    baseUrl + "/api/v1/embed/" + channelId + "/exchange", HttpMethod.POST,`,
    `                    new HttpEntity<>(body, headers), Map.class).getBody();`,
    `            if (data == null || data.get("sessionToken") == null) {`,
    `                return ResponseEntity.status(502).body(Map.of("error", "mint failed"));`,
    `            }`,
    `            if (data.get("identityRejected") != null) {`,
    `                log.warn("identity rejected: {}", data.get("identityRejected")); // 多为 SSO 密钥配错`,
    `            }`,
    `            return ResponseEntity.ok()`,
    `                    .header("Cache-Control", "no-store")`,
    `                    .body(Map.of("token", data.get("sessionToken"),`,
    `                            "expiresIn", data.get("expiresIn")));`,
    `        } catch (Exception e) {`,
    `            return ResponseEntity.status(502).body(Map.of("error", "mint failed"));`,
    `        }`,
    `    }`,
    `}`,
  ].join('\n')
}

/** @deprecated Use buildSecureServerNodeExample */
export function buildSecureServerExample(channelId: string, opts?: { baseUrl?: string }) {
  return buildSecureServerNodeExample(channelId, opts)
}

export function buildSecureServerExamples(channelId: string, opts?: { baseUrl?: string }) {
  return [
    buildSecureServerNodeExample(channelId, opts),
    '',
  ].join('\n')
}

/** Listen for context injected by the parent page (embed host). */
export function onEmbedHostContext(handler: (payload: Record<string, unknown>) => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'set_context') return
    handler(e.data.payload || {})
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/** Notify the parent page that the visitor tapped "sign in" (required mode). */
export function postEmbedLoginRequested(channelId: string) {
  postToParent(
    { type: 'login_requested', channel_id: channelId },
    { sensitive: false },
  )
}

/** Host tells the widget its login requirement blocked a token mint (401 at the endpoint). */
export function onEmbedHostLoginRequired(handler: () => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'login_required') return
    handler()
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/** Host tells the widget the token endpoint failed for a non-auth reason. */
export function onEmbedHostTokenError(handler: () => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'token_error') return
    handler()
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/**
 * Host tells the widget the identity changed (logout / account switch): drop the local
 * session handle BEFORE the next provide_token arrives, so the new identity starts clean.
 */
export function onEmbedHostIdentityReset(handler: () => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'identity_reset') return
    handler()
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/** Listen for a publish token provided by the parent host page. */
export function onEmbedHostToken(handler: (token: string, channelId?: string) => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'provide_token') return
    const token = String(e.data.token || '').trim()
    if (!token) return
    handler(token, e.data.channel_id)
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/** Listen for locale changes from the parent host page. */
export function onEmbedHostLocale(handler: (locale: string) => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'set_locale') return
    const locale = String(e.data.payload?.locale || e.data.locale || '').trim()
    if (!locale) return
    handler(locale)
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/**
 * 问宿主「面板现在是否展开」。
 *
 * 用户可能在嵌入页就绪前就点开面板，那条 `panel_open` 会落空（收端还没注册监听）；
 * 挂载后主动问一次，宿主只在展开时回一条 `panel_open`，预取时机就不会丢。
 */
export function requestEmbedHostPanelState() {
  postToParent({ type: 'panel_state_request' })
}

/** Listen for the host panel being opened (首次展开时触发一次预取时机)。 */
export function onEmbedHostPanelOpen(handler: () => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'panel_open') return
    handler()
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}

/** Listen for a pre-filled query from the parent host page. */
export function onEmbedHostOpenWithQuery(handler: (query: string) => void) {
  const listener = (e: MessageEvent) => {
    if (!isTrustedParentMessage(e) || e.data.type !== 'open_with_query') return
    const query = String(e.data.payload?.query || e.data.query || '').trim()
    if (!query) return
    handler(query)
  }
  window.addEventListener('message', listener)
  return () => window.removeEventListener('message', listener)
}
