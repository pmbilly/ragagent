import { get, post, put, del } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

// ===== Types =====

export type VectorStoreEntity = components['schemas']['VectorStoreRespVo'] & Required<Pick<components['schemas']['VectorStoreRespVo'], 'connectionConfig' | 'engineType' | 'indexConfig' | 'name' | 'readOnly' | 'source'>>

export type VectorStoreTypeInfo = Omit<components['schemas']['VectorStoreTypeVo'], 'connectionFields' | 'indexFields'> & {
  connectionFields: FieldSchema[]
  indexFields: FieldSchema[]
} & Required<Pick<components['schemas']['VectorStoreTypeVo'], 'displayName' | 'type'>>

export type FieldSchema = Omit<components['schemas']['FieldInfoVo'], 'default'> & {
  default?: any
  // Inclusive bounds for number fields (omitempty on the backend). When
  // absent the UI falls back to per-field heuristics (isReplicaField).
} & Required<Pick<components['schemas']['FieldInfoVo'], 'name' | 'required' | 'type'>>

// ===== API Functions =====

export function listVectorStoreTypes(): Promise<VectorStoreTypeInfo[]> {
  return get('/api/admin/v1/vector-stores/types')
}

export function listVectorStores(): Promise<VectorStoreEntity[]> {
  return get('/api/admin/v1/vector-stores')
}

export function createVectorStore(data: Partial<VectorStoreEntity>) {
  return post('/api/admin/v1/vector-stores', data)
}

export function updateVectorStore(id: string, data: Partial<VectorStoreEntity>) {
  return put(`/api/admin/v1/vector-stores/${id}`, data)
}

export function deleteVectorStore(id: string) {
  return del(`/api/admin/v1/vector-stores/${id}`)
}

export function testVectorStoreRaw(data: { engineType: string; connectionConfig: any }): Promise<any> {
  return post('/api/admin/v1/vector-stores/test', data)
}

export function testVectorStoreById(id: string): Promise<any> {
  return post(`/api/admin/v1/vector-stores/${id}/test`, {})
}
