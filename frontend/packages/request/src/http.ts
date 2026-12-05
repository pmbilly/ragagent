import axios, { type AxiosInstance } from 'axios'
import {
  isApiEnvelope,
  unwrapEnvelope,
  withHttpStatus,
  type WithStatus,
} from './envelope.ts'

/** 刷新失败时给用户的两条文案（由应用翻译后注入）。 */
export interface AuthRefreshMessages {
  pleaseRelogin: string
  tokenRefreshFailed: string
}

/**
 * 由应用注入的易变来源。
 *
 * 包内不感知登录态从哪来（console 用 Sa-Token 会话、widget 用 Embed 票）、文案怎么翻译、
 * 刷新走哪条链路——这些随应用变化，构造时传进来。
 */
export interface HttpClientOptions {
  /** API 基础路径（应用侧通常返回 `import.meta.env.BASE_URL` 去尾斜杠）。 */
  baseUrl: string
  /** 当前访问 token；无登录态返回 null。 */
  getToken: () => string | null
  /** 当前激活租户 ID；无则返回 null。 */
  getTenantId: () => string | null
  /** 当前语言（写入 Accept-Language）。 */
  getLanguage: () => string
  /** 文案翻译；未注册 i18n 时应回退为 key 本身。 */
  translate: (key: string, params?: Record<string, unknown>) => string
  /** 是否处于嵌入页（`/embed/` 开头）。 */
  isEmbedPage: () => boolean
  /** 刷新访问 token（单飞由实现侧保证），失败时实现侧已清理凭据并跳转登录。 */
  refreshAccessToken: (messages: AuthRefreshMessages) => Promise<string>
  /** 嵌入页是否已注册换票函数。 */
  hasEmbedTokenRefresher: () => boolean
  /** 换一张嵌入会话票（单飞由实现侧保证）；无注册者或失败返回 null。 */
  refreshEmbedToken: () => Promise<string | null>
  /** 生成一次请求 ID（写入 X-Request-ID）。 */
  newRequestId: () => string
  /** 上传大小上限（MB），仅用于 413 文案。 */
  maxFileSizeMb: number
}

export interface HttpClient {
  /** 底层实例；重放与自定义 adapter 需要它。 */
  instance: AxiosInstance
  get: <T = any>(url: string, config?: any) => Promise<WithStatus<T>>
  getDown: (url: string) => Promise<Blob>
  postUpload: (
    url: string,
    data?: any,
    onUploadProgress?: (progressEvent: any) => void,
    config?: any,
  ) => Promise<WithStatus<any>>
  postChat: <T = any>(url: string, data?: any) => Promise<T>
  post: <T = any>(url: string, data?: any, config?: any) => Promise<WithStatus<T>>
  put: <T = any>(url: string, data?: any, config?: any) => Promise<WithStatus<T>>
  patch: <T = any>(url: string, data?: any, config?: any) => Promise<WithStatus<T>>
  del: <T = any>(url: string, data?: any, config?: any) => Promise<WithStatus<T>>
  unwrapEnvelope: <T = any>(payload: any) => T
}

// 邀请链接落地页（/auth/invitations/lookup、/auth/register-by-invite）面向匿名访客：
// 这里的 401 必须交给页面呈现（如链接过期），不能触发「刷新 → 跳登录」。
// '/auth/register' 已用子串匹配覆盖 '/auth/register-by-invite'。
const PUBLIC_AUTH_PATHS = ['/auth/auto-setup', '/auth/login', '/auth/register', '/auth/oidc/', '/auth/invitations/lookup', '/api/v1/embed/']

function isPublicAuthRequest(url?: string): boolean {
  if (!url) return false
  return PUBLIC_AUTH_PATHS.some((p) => url.includes(p))
}

export function createHttpClient(options: HttpClientOptions): HttpClient {
  const {
    baseUrl,
    getToken,
    getTenantId,
    getLanguage,
    translate,
    isEmbedPage,
    refreshAccessToken,
    hasEmbedTokenRefresher,
    refreshEmbedToken,
    newRequestId,
    maxFileSizeMb,
  } = options

  const t = (key: string) => translate(key)

  const instance = axios.create({
    baseURL: baseUrl,
    timeout: 30000,
    headers: {
      'Content-Type': 'application/json',
      'X-Request-ID': `${newRequestId()}`,
    },
  })

  instance.interceptors.request.use(
    (config) => {
      const existingAuth = config.headers?.Authorization ?? config.headers?.authorization
      const isEmbedAuth = typeof existingAuth === 'string' && existingAuth.startsWith('Embed ')
      const isEmbedPath = typeof config.url === 'string' && config.url.includes('/api/v1/embed/')

      // 嵌入渠道用 Embed token；本地会话令牌不得覆盖它（否则嵌入调试页会 401）
      if (!isEmbedAuth) {
        const token = getToken()
        if (token) {
          config.headers.Authorization = `Bearer ${token}`
        }
      }

      config.headers['Accept-Language'] = getLanguage()

      // 跨空间访问：只要应用写过激活空间就恒附 X-Tenant-ID。
      // 不做「等于 home 空间就省略」的短路——任何把租户键写成激活空间的代码
      // （OIDC 回调、用户菜单刷新、路由 hydrate）都会让这条优化变成
      // 「切换之后只有第一批请求带 header」，后端仍跑在 home 空间。
      // 后端已允许该 header 指向自家空间，恒附不引入新风险。
      if (!isEmbedAuth && !isEmbedPath) {
        const selectedTenantId = getTenantId()
        if (selectedTenantId) {
          config.headers['X-Tenant-ID'] = selectedTenantId
        }
      }

      config.headers['X-Request-ID'] = `${newRequestId()}`
      return config
    },
    (error) => Promise.reject(error),
  )

  instance.interceptors.response.use(
    (response) => {
      const { status, data } = response
      if (status >= 200 && status < 300) {
        // 统一外壳 → 就地解包成 data（全前端唯一解包点）；2xx 但 code!=0 也按失败处理
        if (isApiEnvelope(data)) {
          if (data.code !== 0) {
            return Promise.reject(withHttpStatus(
              { status, message: data.message, code: data.code, data: data.data }, status))
          }
          return withHttpStatus(data.data, status)
        }
        return withHttpStatus(data, status)
      }
      return Promise.reject(withHttpStatus(data, status))
    },
    async (error: any) => {
      const originalRequest = error.config

      if (!error.response) {
        return Promise.reject({ message: t('error.networkError') })
      }

      // 下载类请求用 responseType: 'blob'，错误体也是 Blob：先读文本再按 JSON 解析，
      // 否则调用方拿不到后端给的错误文案（只看到空对象，或直接抛 InvalidStateError）。
      if (typeof Blob !== 'undefined' && error.response.data instanceof Blob) {
        try {
          const text = await error.response.data.text()
          try {
            error.response.data = JSON.parse(text)
          } catch {
            error.response.data = text ? { message: text } : {}
          }
        } catch {
          error.response.data = {}
        }
      }

      // 公开接口（auto-setup / login / register / oidc / 邀请链接）的 401 不走刷新，
      // 直接返回错误——但嵌入会话票（ems_，30 分钟 TTL）过期要先换票 + 重放原请求一次。
      if ((error.response.status === 401 || error.response.status === 403) && isPublicAuthRequest(originalRequest?.url)) {
        const { status, data } = error.response
        const msg = typeof data === 'object'
          ? (typeof data?.error === 'string' ? data.error : (data?.error?.message || data?.message))
          : data
        const embedAuth = String(originalRequest?.headers?.Authorization ?? originalRequest?.headers?.authorization ?? '')
        // /exchange 是换票动作本身，排除它避免与单飞的换票调用互等。
        const canRetryEmbed = status === 401
          && embedAuth.startsWith('Embed ')
          && !originalRequest._embedRetry
          && !String(originalRequest?.url || '').includes('/exchange')
          && hasEmbedTokenRefresher()
        if (canRetryEmbed) {
          originalRequest._embedRetry = true
          const fresh = await refreshEmbedToken()
          if (fresh) {
            originalRequest.headers.Authorization = 'Embed ' + fresh
            return instance(originalRequest)
          }
        }
        return Promise.reject(withHttpStatus({ status, message: msg || t('error.invalidCredentials') }, status))
      }

      // 嵌入页：无本地会话令牌可刷，直接拒绝，勿走刷新 → /login
      if (error.response.status === 401 && isEmbedPage()) {
        const { status, data } = error.response
        const msg = typeof data === 'object'
          ? (typeof data?.error === 'string' ? data.error : (data?.error?.message || data?.message))
          : data
        return Promise.reject(withHttpStatus({ status, message: msg || t('error.invalidCredentials') }, status))
      }

      // 401 且非刷新请求本身：刷新后重放一次
      if (error.response.status === 401 && !originalRequest._retry && !originalRequest.url?.includes('/auth/refresh')) {
        originalRequest._retry = true
        try {
          const token = await refreshAccessToken({
            pleaseRelogin: t('error.pleaseRelogin'),
            tokenRefreshFailed: t('error.tokenRefreshFailed'),
          })
          originalRequest.headers.Authorization = 'Bearer ' + token
          return instance(originalRequest)
        } catch (refreshError) {
          // 刷新实现已清理凭据并跳转登录。
          return Promise.reject(refreshError)
        }
      }

      // 网关/重启窗口：nginx 502/503/504 的错误体通常是 HTML，直接透出会把整段
      // HTML 当成 toast 文案；统一按「服务不可达」提示。
      if ([502, 503, 504].includes(error.response.status)) {
        return Promise.reject(withHttpStatus({
          status: error.response.status,
          message: t('error.networkError'),
        }, error.response.status))
      }

      // Nginx 413 Request Entity Too Large
      const ERR_ENTITY_TOO_LARGE = 413
      if (error.response.status === ERR_ENTITY_TOO_LARGE) {
        return Promise.reject(withHttpStatus({
          status: ERR_ENTITY_TOO_LARGE,
          message: translate('error.fileSizeExceeded', { size: maxFileSizeMb }),
          success: false,
        }, ERR_ENTITY_TOO_LARGE))
      }

      const { status, data } = error.response
      // 抛出的错误带上 HTTP 状态码，方便上层判断 401 等场景。
      // 后端错误体两形态并存（迁移期，见 docs/api-response-convention.md）：
      //   - @ApiResult 路由：{ code, message, data }（data 承载 details）
      //   - 其余路由：{ error: { code, message, details } } 或 { error: "…" }
      // 这里按形态提取顶层 message；其余字段靠下面的 ...data 摊平
      // ⇒ 消费端 err.message 恒可用，err.code / err.error?.code 按后端形态各自可读
      let errorMessage: string | undefined
      if (typeof data === 'object') {
        if (typeof data?.error === 'string') {
          errorMessage = data.error
        } else if (data?.error?.message) {
          errorMessage = data.error.message
        } else {
          errorMessage = data?.message
        }
      } else if (typeof data === 'string') {
        errorMessage = data
      }
      return Promise.reject(withHttpStatus({
        status,
        message: errorMessage,
        ...(typeof data === 'object' ? data : {}),
      }, status))
    },
  )

  return {
    instance,
    unwrapEnvelope,
    get: <T = any>(url: string, config?: any) => instance.get<T>(url, config) as unknown as Promise<WithStatus<T>>,
    // 下载走 fetch 适配器：blob 响应下，XHR 包装脚本（Vue Devtools 等）读 responseText
    // 会抛 InvalidStateError，控制台每次预览都留一条红字。
    getDown: async (url: string) => await instance.get<Blob>(url, {
      responseType: 'blob',
      adapter: 'fetch',
    }) as unknown as Blob,
    postUpload: (
      url: string,
      data = {},
      onUploadProgress?: (progressEvent: any) => void,
      config: any = {},
    ) => instance.post(url, data, {
      ...config,
      timeout: config.timeout ?? 10 * 60 * 1000,
      headers: {
        'Content-Type': 'multipart/form-data',
        'X-Request-ID': `${newRequestId()}`,
        ...(config.headers || {}),
      },
      onUploadProgress: onUploadProgress || config.onUploadProgress,
    }) as unknown as Promise<WithStatus<any>>,
    postChat: <T = any>(url: string, data = {}) => instance.post(url, data, {
      // SSE 流：body 是字符串，不带 $httpStatus（见 WithStatus 的适用范围）
      headers: {
        'Content-Type': 'text/event-stream;charset=utf-8',
        'X-Request-ID': `${newRequestId()}`,
      },
    }) as unknown as Promise<T>,
    post: <T = any>(url: string, data = {}, config?: any) => instance.post<T>(url, data, config) as unknown as Promise<WithStatus<T>>,
    put: <T = any>(url: string, data = {}, config?: any) => instance.put<T>(url, data, config) as unknown as Promise<WithStatus<T>>,
    patch: <T = any>(url: string, data = {}, config?: any) => instance.patch<T>(url, data, config) as unknown as Promise<WithStatus<T>>,
    del: <T = any>(url: string, data?: any, config?: any) => instance.delete<T>(url, { data, ...config }) as unknown as Promise<WithStatus<T>>,
  }
}
