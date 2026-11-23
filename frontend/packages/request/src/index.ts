/**
 * `@ragagent/request` 唯一出口。
 *
 * 只含与业务无关的请求机制；登录态、租户、语言、文案、刷新与换票由应用在
 * 构造 {@link createHttpClient} 时注入。
 */
export { createHttpClient } from './http.ts'
export type { AuthRefreshMessages, HttpClient, HttpClientOptions } from './http.ts'
export { isApiEnvelope, unwrapEnvelope, withHttpStatus } from './envelope.ts'
export type { WithStatus } from './envelope.ts'
