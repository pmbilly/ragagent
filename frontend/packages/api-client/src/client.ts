/**
 * RagAgent API 客户端工厂：openapi-fetch + 鉴权/多语言中间件 + ApiResponse 解包。
 *
 * 外壳是 framework/web 的 ApiResponse{code,message,data}——code===0 成功返回 data，
 * 否则抛 ApiError（code 与 message 原样带出）。SSE（text/event-stream）原样透传。
 */
import createClient, { type Client, type Middleware } from 'openapi-fetch'
import type { paths } from './schema'

export interface ApiClientOptions {
  baseUrl: string
  getToken: () => string | null
  getLanguage: () => string
  fetch?: typeof fetch
}

export class ApiError extends Error {
  // 显式声明字段而不用参数属性：Node 的类型剥离模式不支持构造器参数属性语法
  code: number
  msg: string

  constructor(code: number, msg: string) {
    super(`API error ${code}: ${msg}`)
    this.name = 'ApiError'
    this.code = code
    this.msg = msg
  }
}

interface Envelope {
  code: number
  message?: string
  data?: unknown
}

export function createApiClient(options: ApiClientOptions): Client<paths> {
  const client = createClient<paths>({
    baseUrl: options.baseUrl,
    fetch: options.fetch,
  })

  const middleware: Middleware = {
    onRequest({ request }) {
      const token = options.getToken()
      if (token) {
        request.headers.set('Authorization', `Bearer ${token}`)
      }
      request.headers.set('Accept-Language', options.getLanguage())
      return request
    },
    async onResponse({ response }) {
      const contentType = response.headers.get('content-type') ?? ''
      // SSE 流式响应原样透传（调用方按帧消费）
      if (contentType.includes('text/event-stream')) {
        return response
      }
      const body = (await response.clone().json()) as Envelope
      if (body.code !== 0) {
        throw new ApiError(body.code, body.message ?? 'unknown error')
      }
      return new Response(JSON.stringify(body.data), {
        status: response.status,
        headers: response.headers,
      })
    },
  }
  client.use(middleware)
  return client
}
