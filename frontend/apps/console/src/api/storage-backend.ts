import { get, post, put, del } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

export type StorageBackendConfig = components['schemas']['StorageConfig']

export type StorageBackend = Omit<components['schemas']['StorageBackendRespVo'], 'config'> & {
  config: StorageBackendConfig
} & Required<Pick<components['schemas']['StorageBackendRespVo'], 'id' | 'name' | 'provider' | 'source' | 'status'>>

export type StorageBackendListResponse = Omit<components['schemas']['StorageBackendListRespVo'], 'items'> & {
  items: StorageBackend[]
}

export const listStorageBackends = (): Promise<StorageBackendListResponse> => get('/api/admin/v1/storage-backends')
export const listStorageBackendTypes = (): Promise<string[]> => get('/api/admin/v1/storage-backends/types')
export const createStorageBackend = (data: Partial<StorageBackend>) => post('/api/admin/v1/storage-backends', data)
export const updateStorageBackend = (id: string, data: Partial<StorageBackend>) => put(`/api/admin/v1/storage-backends/${id}`, data)
export const deleteStorageBackend = (id: string) => del(`/api/admin/v1/storage-backends/${id}`)
export const setDefaultStorageBackend = (id: string) => put(`/api/admin/v1/storage-backends/${id}/default`, {})
export const testStorageBackend = (data: Partial<StorageBackend>) => post('/api/admin/v1/storage-backends/test', data)
export const testStorageBackendByID = (id: string) => post(`/api/admin/v1/storage-backends/${id}/test`, {})
