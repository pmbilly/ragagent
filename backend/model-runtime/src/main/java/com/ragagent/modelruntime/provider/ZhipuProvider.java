package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 智谱 BigModel。
 */
public class ZhipuProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.ZHIPU,
                "智谱 BigModel",
                "glm-4.7, embedding-3, rerank, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.ZHIPU_CHAT_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.ZHIPU_EMBEDDING_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.ZHIPU_RERANK_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.ZHIPU_CHAT_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Zhipu AI");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
