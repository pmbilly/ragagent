package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 魔搭 ModelScope，OpenAI 兼容模式。
 */
public class ModelScopeProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.MODELSCOPE,
                "魔搭 ModelScope",
                "Qwen/Qwen3-8B, Qwen/Qwen3-Embedding-8B, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.MODELSCOPE_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.MODELSCOPE_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.MODELSCOPE_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 校验顺序：baseURL → API key → model name
        if (config.baseUrl().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.BASE_URL_REQUIRED, 400, "ModelScope provider");
        }
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "ModelScope provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
