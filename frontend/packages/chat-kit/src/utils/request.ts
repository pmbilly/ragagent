/**
 * 请求层的**装配层**：把 `@ragagent/request` 的机制接到本应用的登录态、租户、
 * 语言与刷新链路上。
 *
 * 机制（拦截器规则、信封解包、动词封装）在包内；本文件只声明「token 从哪来、
 * 租户从哪来、文案怎么翻、401 刷新与 Embed 换票走哪条链路」。console 与 widget
 * 拆分后各自保留一份自己的装配。
 *
 * 对调用方而言导出面不变：`src/api/**` 与 store 仍从 `@/utils/request` 取用。
 */
import { createHttpClient, unwrapEnvelope, type WithStatus } from '@ragagent/request'
import { StorageKeys } from '@ragagent/shared-utils/storageKeys'
import { generateRandomString, MAX_FILE_SIZE_MB } from './index'
import { activeLocale, tText } from '@ragagent/shared-utils/activeI18n'
import { getApiBaseUrl } from '@ragagent/shared-utils/api-base'
import {
  forceReloginRedirect,
  isEmbedPage,
  refreshAccessTokenShared,
} from './authRefresh'
import {
  hasEmbedTokenRefresher,
  refreshEmbedTokenShared,
} from './embedTokenRefresh'

const http = createHttpClient({
  baseUrl: getApiBaseUrl(),
  getToken: () => localStorage.getItem(StorageKeys.token),
  getTenantId: () => localStorage.getItem(StorageKeys.selectedTenantIdSnake),
  getLanguage: activeLocale,
  translate: (key, params) => tText(key, params),
  isEmbedPage,
  refreshAccessToken: (messages) => refreshAccessTokenShared({ messages }),
  hasEmbedTokenRefresher,
  refreshEmbedToken: refreshEmbedTokenShared,
  newRequestId: () => generateRandomString(12),
  maxFileSizeMb: MAX_FILE_SIZE_MB,
})

export { unwrapEnvelope, forceReloginRedirect, refreshAccessTokenShared }
export type { WithStatus }

export const { get, getDown, postUpload, postChat, post, put, patch, del } = http

/** 活动租户 id（URL 租户子资源 `/tenants/{id}/config/*` 用；与 X-Tenant-ID 头同源）。 */
export function activeTenantId(): string | null {
  return localStorage.getItem(StorageKeys.selectedTenantIdSnake)
}

/** 当前用户语言（供缓存新鲜度判定等非请求场景使用）。 */
export function getCurrentLanguage(): string {
  return activeLocale()
}
