import { get, post, postUpload, put, del } from '@ragagent/chat-kit/utils/request.ts';
import { tText } from '@ragagent/shared-utils/activeI18n'
import { ModelInUseError, modelInUseErrorFromRequest } from './modelUsage'
import type { components } from '@ragagent/api-client'

export * from './modelUsage'

const t = (key: string) => tText(key)

// 模型类型定义（键名 = 后端 JSON 字段名，camelCase）
export type ModelConfig = Omit<components['schemas']['ModelDetailRespVo'], 'type' | 'source' | 'parameters' | 'credentials' | 'tenantId'> & {
  // 创建请求不携带 tenantId（由服务端从会话注入）；读取 response 时仍会出现，
  // 因此保留可选字符串，避免把「客户端可构造的 payload」错当成服务端返回。
  tenantId?: string
  type: 'KnowledgeQA' | 'Embedding' | 'Rerank' | 'VLLM' | 'ASR'
  source: 'local' | 'remote'
  parameters: components['schemas']['ModelParametersRequest']
  credentials?: Record<ModelCredentialField, { configured: boolean }>
} & Required<Pick<components['schemas']['ModelDetailRespVo'], 'name'>>

// 创建模型
export function createModel(data: ModelConfig): Promise<ModelConfig> {
  return new Promise((resolve, reject) => {
    post('/api/admin/v1/models', data)
      .then((response: any) => {
        if (response && response.id) {
          resolve(response);
        } else {
          reject(new Error(response?.message || t('error.model.createFailed')));
        }
      })
      .catch((error: any) => {
        console.error('Failed to create model:', error);
        reject(error);
      });
  });
}

// 获取模型列表
export function listModels(type?: string): Promise<ModelConfig[]> {
  return new Promise((resolve, reject) => {
    const url = `/api/admin/v1/models`;
    get(url)
      .then((response: any) => {
        const items: ModelConfig[] = Array.isArray(response) ? response : [];
        resolve(type ? items.filter((item: ModelConfig) => item.type === type) : items);
      })
      .catch((error: any) => {
        console.error('Failed to list models:', error);
        // 抛出而非吞掉：调用方（含缓存层）才能区分「真失败」与「成功但无模型」，
        // 避免把一次瞬时失败的空结果缓存下来。各 UI 调用点均已 try/catch 兜底。
        reject(error);
      });
  });
}

// 获取单个模型
export function getModel(id: string): Promise<ModelConfig> {
  return new Promise((resolve, reject) => {
    get(`/api/admin/v1/models/${id}`)
      .then((response: any) => {
        if (response && response.id) {
          resolve(response);
        } else {
          reject(new Error(response?.message || t('error.model.getFailed')));
        }
      })
      .catch((error: any) => {
        console.error('Failed to get model:', error);
        reject(error);
      });
  });
}

// 更新模型
export function updateModel(id: string, data: Partial<ModelConfig>): Promise<ModelConfig> {
  return new Promise((resolve, reject) => {
    put(`/api/admin/v1/models/${id}`, data)
      .then((response: any) => {
        if (response && response.id) {
          resolve(response);
        } else {
          reject(new Error(response?.message || t('error.model.updateFailed')));
        }
      })
      .catch((error: any) => {
        console.error('Failed to update model:', error);
        reject(error);
      });
  });
}

// 删除模型（204 无响应体：成功即无异常）
export function deleteModel(id: string): Promise<void> {
  return new Promise((resolve, reject) => {
    del(`/api/admin/v1/models/${id}`)
      .then(() => resolve())
      .catch((error: any) => {
        console.error('Failed to delete model:', error);
        if (error instanceof ModelInUseError) {
          reject(error)
          return
        }
        const conflict = modelInUseErrorFromRequest(error)
        if (conflict) {
          reject(conflict)
          return
        }
        reject(error);
      });
  });
}

export type ModelDebugOptions = components['schemas']['Options']

export type ModelDebugResult = Omit<components['schemas']['ModelDebugRespVo'], 'rawResponse'> & {
  rawResponse: unknown
} & Required<Pick<components['schemas']['ModelDebugRespVo'], 'elapsedMs' | 'error' | 'observations' | 'ok' | 'request'>>

export async function debugModel(
  id: string,
  data: {
    input?: string
    documents?: string[]
    options?: ModelDebugOptions
    file?: File | null
  },
): Promise<ModelDebugResult> {
  const form = new FormData()
  form.append('input', data.input || '')
  form.append('documents', JSON.stringify(data.documents || []))
  form.append('options', JSON.stringify(data.options || {}))
  if (data.file) form.append('file', data.file)
  const response: any = await postUpload(
    `/api/admin/v1/models/${id}/debug`,
    form,
    undefined,
    { timeout: 300000 },
  )
  // 调试结果恒 200 且为裸对象（运行时错误在 result.ok/error 里）
  if (response && typeof response.ok === 'boolean') return response
  throw new Error(response?.error?.message || response?.message || t('error.model.getFailed'))
}

// ----------------------------------------------------------------------------
// Model credential subresource. See mcp-service.ts for the matching MCP API
// shape and the design notes in internal/handler/dto/mcp.go.
// ----------------------------------------------------------------------------

export type ModelCredentialField = 'apiKey' | 'appSecret'

export type ModelCredentialsResponse = Omit<components['schemas']['ModelCredentialsRespVo'], 'fields'> & {
  fields: Record<ModelCredentialField, { configured: boolean }>
}

export async function putModelCredentials(
  id: string,
  body: { apiKey?: string; appSecret?: string },
): Promise<ModelCredentialsResponse> {
  const response: any = await put(`/api/admin/v1/models/${id}/credentials`, body)
  return response as ModelCredentialsResponse
}

export async function deleteModelCredentialField(
  id: string,
  field: ModelCredentialField,
): Promise<void> {
  await del(`/api/admin/v1/models/${id}/credentials/${field}`)
}

