import { reactive, watch } from 'vue'
import { defineStore } from 'pinia'
import { getMessageList } from '@ragagent/shared-chat/api/chat/index.ts'
import { useAuthStore } from '@ragagent/shared-chat/stores/auth.ts'
import { createSessionActivityState, type SessionActivity } from './sessionActivityState'

export const useSessionActivityStore = defineStore('sessionActivity', () => {
  const entries = reactive<Record<string, SessionActivity>>({})
  const activity = createSessionActivityState(entries, async sessionId => {
    const result: any = await getMessageList({ sessionId: sessionId, limit: 20, created_at: '' })
    // 裸数组：响应体即消息列表
    return Array.isArray(result) ? result : []
  })
  const auth = useAuthStore()
  watch(() => [auth.user?.id, auth.effectiveTenantId], activity.clear, { flush: 'sync' })
  return { entries, ...activity }
})
