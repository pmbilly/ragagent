package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * OpenRouter。
 */
public class OpenRouterProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.OPENROUTER,
                "OpenRouter",
                "openai/gpt-5.2-chat, google/gemini-3-flash-preview, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.OPENROUTER_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.OPENROUTER_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.OPENROUTER_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 只校验 API key
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "OpenRouter provider");
        }
    }
}
