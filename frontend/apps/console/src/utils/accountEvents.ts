const USER_UPDATED_EVENT = 'ragagent:user-updated'

/**
 * 当前用户资料（头像/昵称等）变更后的进程内通知。
 * 右上角用户菜单自带本地副本，收到通知后重新拉取 /auth/me。
 */
export function notifyUserUpdated(): void {
  window.dispatchEvent(new Event(USER_UPDATED_EVENT))
}

/** 订阅资料变更；返回取消订阅函数。 */
export function onUserUpdated(handler: () => void): () => void {
  window.addEventListener(USER_UPDATED_EVENT, handler)
  return () => window.removeEventListener(USER_UPDATED_EVENT, handler)
}
