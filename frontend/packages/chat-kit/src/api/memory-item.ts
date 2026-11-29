import { del } from '../utils/request.ts'

/**
 * 记忆条目的最小共享面：会话里的「这条记忆不对」只需要删除一条。
 *
 * <p>记忆列表/设置/清空在 console 的 `apps/console/src/api/memory.ts`。</p>
 */
export function deleteMemoryItem(id: string) {
  return del<void>(`/api/admin/v1/memory/items/${encodeURIComponent(id)}`)
}
