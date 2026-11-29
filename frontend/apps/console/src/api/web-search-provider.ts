import { get, post, put, del } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

// WebSearchProviderEntity represents a configured web search provider instance
export type WebSearchProviderEntity = Omit<components['schemas']['WebSearchProviderRespVo'], 'parameters' | 'credentials'> & {
  parameters: components['schemas']['WebSearchProviderParams']
  credentials?: Record<WebSearchCredentialField, { configured: boolean }>
} & Required<Pick<components['schemas']['WebSearchProviderRespVo'], 'name' | 'provider'>>

// WebSearchProviderTypeInfo describes metadata for a provider type
export type WebSearchProviderTypeInfo = Omit<components['schemas']['WebSearchProviderTypeVo'], 'configFields'> & {
  configFields?: WebSearchProviderConfigField[]
} & Required<Pick<components['schemas']['WebSearchProviderTypeVo'], 'id' | 'name' | 'requiresApiKey'>>

export interface WebSearchProviderConfigField {
  key: string
  label: string
  labelKey?: string
  type: 'select'
  required?: boolean
  default?: string
  description?: string
  descriptionKey?: string
  options?: Array<{ label: string; labelKey?: string; value: string }>
}

// Create a new web search provider
export function createWebSearchProvider(data: Partial<WebSearchProviderEntity>) {
  return post('/api/admin/v1/web-search-providers', data)
}

// List all web search providers for the current tenant
export async function listWebSearchProviders(): Promise<{ data: WebSearchProviderEntity[] }> {
  // 后端 200 裸数组（§2.1）；适配成消费端既有的 { data } 契约
  const resp = (await get('/api/admin/v1/web-search-providers')) as unknown as WebSearchProviderEntity[]
  return { data: Array.isArray(resp) ? resp : [] }
}

// Get a single web search provider by ID
export function getWebSearchProvider(id: string) {
  return get(`/api/admin/v1/web-search-providers/${id}`)
}

// Update an existing web search provider
export function updateWebSearchProvider(id: string, data: Partial<WebSearchProviderEntity>) {
  return put(`/api/admin/v1/web-search-providers/${id}`, data)
}

// Delete a web search provider
export function deleteWebSearchProvider(id: string) {
  return del(`/api/admin/v1/web-search-providers/${id}`)
}

// Get available provider types (for dynamic form rendering)
export function listWebSearchProviderTypes(): Promise<WebSearchProviderTypeInfo[]> {
  return get('/api/admin/v1/web-search-providers/types')
}

// ----------------------------------------------------------------------------
// Web search provider credential subresource.
// ----------------------------------------------------------------------------

export type WebSearchCredentialField = 'apiKey'

export type WebSearchCredentialsResponse = Omit<components['schemas']['WebSearchCredentialsRespVo'], 'fields'> & {
  fields: Record<WebSearchCredentialField, { configured: boolean }>
}

export async function putWebSearchProviderCredentials(
  id: string,
  body: Partial<Record<WebSearchCredentialField, string>>,
): Promise<WebSearchCredentialsResponse> {
  const response: any = await put(`/api/admin/v1/web-search-providers/${id}/credentials`, body)
  return (response.data ?? response) as WebSearchCredentialsResponse
}

export async function deleteWebSearchProviderCredentialField(
  id: string,
  field: WebSearchCredentialField,
): Promise<void> {
  await del(`/api/admin/v1/web-search-providers/${id}/credentials/${field}`)
}

// Test a web search provider connection.
// If id is provided, tests the existing saved provider.
// If data is provided, tests with raw credentials (no persistence).
export function testWebSearchProvider(id?: string, data?: { provider: string; parameters: any }): Promise<any> {
  if (id) {
    return post(`/api/admin/v1/web-search-providers/${id}/test`, {})
  }
  return post('/api/admin/v1/web-search-providers/test', data || {})
}
