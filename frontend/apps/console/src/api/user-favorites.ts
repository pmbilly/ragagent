// API client for per-user starred resources (DB-backed; see migration
// 000047 and favorite/controller/UserFavoriteController).
//
// The backend authoritatively scopes favorites to the active (user, tenant)
// pair from the auth context — these helpers therefore never pass userId
// or tenantId, and a tenant switch automatically points reads at the
// right namespace.

import { get, post, del } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

export type FavoriteResourceType = 'kb' | 'agent'

export type FavoriteEntry = components['schemas']['FavoriteRespVo'] & Required<Pick<components['schemas']['FavoriteRespVo'], 'createdAt' | 'resourceId' | 'resourceType' | 'tenantId' | 'userId'>>

export function listFavorites(type: FavoriteResourceType) {
  return get<FavoriteEntry[]>(`/api/admin/v1/user/favorites?type=${encodeURIComponent(type)}`)
}

export function addFavorite(type: FavoriteResourceType, id: string) {
  return post('/api/admin/v1/user/favorites', { type, id })
}

export function removeFavorite(type: FavoriteResourceType, id: string) {
  return del(`/api/admin/v1/user/favorites/${encodeURIComponent(type)}/${encodeURIComponent(id)}`)
}
