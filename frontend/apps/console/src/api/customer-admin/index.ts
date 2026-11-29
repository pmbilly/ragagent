import { del, get, put } from '@ragagent/chat-kit/utils/request.ts'

/**
 * C 端客户管理面（租户管理员）。
 *
 * 只到账号维度：列表/详情/启停/配额/删除，**没有**记忆或会话内容读取——
 * 宿主能管客户账号，读不到客户私人记忆（后端有源码守卫钉着）。
 */
export interface CustomerRow {
  id: string
  displayName: string
  /** active / disabled */
  status: string
  /** 宿主用户标识，只回显尾部 4 位 */
  identifierMasked: string
  /** 配额 JSON 字符串（后端原样透传） */
  quota: string
  /** 记忆条数（只给计数，内容不可读） */
  memoryCount: number
  /** 会话数（按 customer_id 归属统计） */
  sessionCount: number
  /** 消息数（用户 + 助手，不含软删） */
  messageCount: number
  /** 最后一条消息时间；没有消息为 null */
  lastActiveAt: string | null
  createdAt: string
  updatedAt: string
}

export interface CustomerPage {
  items: CustomerRow[]
  total: number
  page: number
  size: number
}

export interface CustomerQuery {
  page?: number
  size?: number
  status?: string
}

export interface CustomerPatch {
  displayName?: string
  quota?: string
  enabled?: boolean
}

function queryString(query: CustomerQuery): string {
  const params = new URLSearchParams()
  if (query.page) params.set('page', String(query.page))
  if (query.size) params.set('size', String(query.size))
  if (query.status) params.set('status', query.status)
  const text = params.toString()
  return text ? `?${text}` : ''
}

/**
 * 列表请求的短缓存 + 在途合并。
 *
 * <p>两个现实问题都需要网络层兜一下：</p>
 * <ul>
 *   <li><b>并发重复</b>：组件挂载与分页/筛选初始化几乎同时触发，合并成一次；</li>
 *   <li><b>重挂载重复</b>：设置页在角色/能力加载完成前会先走 denied 分支再切回，
 *       面板被重新挂载，间隔通常 100~800ms —— 2s 内的同参数结果直接复用。</li>
 * </ul>
 *
 * <p>写入类操作（启停、删除）会先清空缓存，所以操作后的列表一定是新数据，不会被这 2s 挡住。</p>
 */
const LIST_CACHE_TTL_MS = 2000
const listCache = new Map<string, { at: number; data: CustomerPage }>()
const inflight = new Map<string, Promise<CustomerPage>>()

function invalidateCache(): void {
  listCache.clear()
}

/** 分页列表（2s 内同参数复用；写入操作会清缓存）。 */
export function listCustomers(query: CustomerQuery = {}): Promise<CustomerPage> {
  const url = `/api/admin/v1/customers${queryString(query)}`

  const cached = listCache.get(url)
  if (cached && Date.now() - cached.at < LIST_CACHE_TTL_MS) {
    return Promise.resolve(cached.data)
  }
  const existing = inflight.get(url)
  if (existing) {
    return existing
  }
  const request = (get(url) as unknown as Promise<CustomerPage>)
    .then((data) => {
      listCache.set(url, { at: Date.now(), data })
      return data
    })
    .finally(() => inflight.delete(url))
  inflight.set(url, request)
  return request
}

/** 详情。 */
export async function getCustomer(id: string): Promise<CustomerRow> {
  return (await get(`/api/admin/v1/customers/${id}`)) as unknown as CustomerRow
}

/** 改展示名 / 配额 / 启停（只传要改的键）。 */
export async function updateCustomer(id: string, patch: CustomerPatch): Promise<CustomerRow> {
  const row = (await put(`/api/admin/v1/customers/${id}`, patch)) as unknown as CustomerRow
  invalidateCache()
  return row
}

/** 删除客户（后端同步硬删该客户的记忆）。 */
export async function deleteCustomer(
  id: string,
): Promise<{ memoriesErased: number; sessionsDeleted: number }> {
  const result = (await del(`/api/admin/v1/customers/${id}`)) as unknown as {
    memoriesErased: number
    sessionsDeleted: number
  }
  invalidateCache()
  return result
}
