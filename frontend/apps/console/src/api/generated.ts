/**
 * OpenAPI 生成客户端的**单一入口锚点**（W5 试点）。
 *
 * 相对路径 import 集中在本文件一处——将来 frontend 启用 workspaces 后
 * 只需把这一行换成 `@ragagent/api-client`，全仓调用点零改动。
 *
 * 生成流水线：`backend/app/target/openapi.json`（OpenApiExportTest 产出）
 * → packages/api-client `npm run gen:api` → schema.d.ts；
 * 契约漂移门：`npm run check:api`（drift 即红）。
 *
 * 与既有 request.ts（axios）的关系：**并存不替代**——存量 266 个手写类型
 * 按域渐进切换（auth→knowledge→session），新代码优先走本客户端。
 * 信封解包在 client 内完成：{code,message,data} → data（code!==0 抛 ApiError）；
 * SSE（text/event-stream）原样透传。
 */
import { createApiClient } from '../../../../packages/api-client/src/client'
import { getApiBaseUrl } from '@ragagent/shared-utils/api-base'
import { activeLocale } from '@ragagent/shared-utils/activeI18n'
import { StorageKeys } from '@ragagent/shared-utils/storageKeys'

export const generatedApiClient = createApiClient({
  baseUrl: getApiBaseUrl(),
  // 嵌入渠道的 Embed token 走既有 request.ts 通道；此处只带后台用户 JWT
  getToken: () => localStorage.getItem(StorageKeys.token),
  getLanguage: () => activeLocale(),
})

export { ApiError } from '../../../../packages/api-client/src/client'
