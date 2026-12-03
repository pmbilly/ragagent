/**
 * `@ragagent/shared-utils` 汇总出口。
 *
 * 需要单一模块粒度时优先用子路径（`@ragagent/shared-utils/storageKeys` 等），
 * 便于测试按模块打桩；这里只是便于一处取多件。
 */
export { StorageKeys, STORAGE_PREFIX } from './storageKeys.ts'
export type { StorageKey } from './storageKeys.ts'
export { hasId, idOf, sameId } from './id.ts'
export type { Id } from './id.ts'
export { activeLocale, setActiveI18n, tText } from './activeI18n.ts'
export { getApiBaseUrl } from './api-base.ts'
export { resolveEmbedBaseUrl } from './embedBaseUrl.ts'
export {
  applyMessageCreatedAt,
  bindServerTurnTimestamps,
  ensureMessageCreatedAt,
  getConversationTimestampModel,
  shouldShowConversationTimestamp,
} from './messageTimestamp.ts'
export * from './sessionGrouping.ts'
