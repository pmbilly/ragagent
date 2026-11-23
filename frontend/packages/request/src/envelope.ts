/**
 * 统一响应外壳的判定与解包。
 *
 * 后端 `@ApiResult` 路由的成功体恒为 `{ code: 0, message: "ok", data: … }`
 * （约定见 docs/api-response-convention.md）。拦截器在 2xx 时就地解包，
 * 裸 fetch 的调用点则必须自己调 {@link unwrapEnvelope} 补齐同一形状。
 */

/**
 * 响应载荷 + HTTP 状态码。
 *
 * `$httpStatus` 让调用方区分「成功形状相同但状态不同」的结果。它被定义为
 * 非枚举属性，因此对对象展开、JSON.stringify 与 Object.keys 不可见，
 * 也不会泄漏进下游载荷。
 *
 * 仅 JSON 响应（对象 / 数组）保证携带它：Blob、字符串与 SSE 流在运行时没有
 * 这个属性，只有在载荷确定为对象时才读 `$httpStatus`。
 */
export type WithStatus<T> = T & {
  /** 该响应的 HTTP 状态码，非枚举。见 {@link WithStatus}。 */
  readonly $httpStatus: number
}

const HTTP_STATUS_KEY = '$httpStatus'

/**
 * 就地给响应载荷挂上非枚举的 `$httpStatus` 并返回同一引用。
 * 原始值（字符串 / 数字 / null）原样返回。
 */
export function withHttpStatus<T>(data: T, status: number): T {
  if (data !== null && typeof data === 'object') {
    Object.defineProperty(data, HTTP_STATUS_KEY, {
      value: status,
      enumerable: false,
      configurable: true,
      writable: false,
    })
  }
  return data
}

/**
 * 外壳判定：只认**恰好由 code / message / data 三个键构成**且 code 为数字的对象，
 * 避免把业务载荷里恰好叫 code / data 的对象误判成外壳。
 * 后端 ApiResponse 若扩展键集，此处同步扩展。
 */
export function isApiEnvelope(d: any): d is { code: number; message?: string; data: any } {
  if (!d || typeof d !== 'object' || Array.isArray(d)) return false
  return typeof d.code === 'number'
    && 'data' in d
    && Object.keys(d).every((k) => k === 'code' || k === 'message' || k === 'data')
}

/**
 * 裸 fetch 的解包入口：把服务端响应还原成**唯一解包点**产出的形状。
 *
 * 绕过 axios 直接 `fetch` 的场景（FormData 上传、SSE 流、二进制下载、独立发布物、
 * 刻意模拟外部视角的请求演练）必须自己补解包，否则拿到的是外壳：读 `.id` / `.token`
 * 之类恒 `undefined`，而且不报错。
 *
 * 形状判定复用拦截器的 {@link isApiEnvelope}，因此业务载荷自带的 `data` 字段不会被
 * 误当信封 —— 也不要手写 `payload.data ?? payload`（那个写法会误伤业务字段）。
 */
export function unwrapEnvelope<T = any>(payload: any): T {
  return isApiEnvelope(payload) ? (payload.data as T) : (payload as T)
}
