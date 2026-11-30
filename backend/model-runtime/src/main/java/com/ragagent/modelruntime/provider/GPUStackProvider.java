package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * GPUStack。
 * Rerank 用独立 BaseURL（/v1 而非 /v1-openai）。
 */
public class GPUStackProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.GPUSTACK,
                "GPUStack",
                "Choose your deployed model on GPUStack",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.GPUSTACK_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.GPUSTACK_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.GPUSTACK_RERANK_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.GPUSTACK_BASE_URL,
                        ModelType.ASR, ProviderBaseURLs.GPUSTACK_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK,
                        ModelType.VLLM, ModelType.ASR),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 校验顺序：baseURL → API key → model name
        if (config.baseUrl().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.BASE_URL_REQUIRED, 400, "GPUStack provider");
        }
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "GPUStack provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
