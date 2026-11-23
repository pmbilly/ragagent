import type { ModelConfig } from '@ragagent/shared-chat/api/model/index.ts'

export type ModelSelectorType = ModelConfig['type']

export function filterModelsByType(
  allModels: ModelConfig[],
  modelType: ModelSelectorType,
): ModelConfig[] {
  if (modelType === 'VLLM') {
    return allModels.filter(
      (m) =>
        m.type === 'VLLM' ||
        (m.type === 'KnowledgeQA' && m.parameters?.supportsVision === true),
    )
  }

  return allModels.filter((m) => m.type === modelType)
}
