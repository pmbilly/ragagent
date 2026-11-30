package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * NVIDIA NIM。
 */
public class NvidiaProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.NVIDIA,
                "NVIDIA",
                "deepseek-ai-deepseek-v3_1, nv-embed-v1, rerank-qa-mistral-4b, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.NVIDIA_CHAT_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.NVIDIA_CHAT_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.NVIDIA_RERANK_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.NVIDIA_CHAT_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "NVIDIA");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
