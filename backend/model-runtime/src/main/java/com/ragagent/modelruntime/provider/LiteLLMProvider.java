package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * LiteLLM 网关。
 *
 * LiteLLM（https://github.com/BerriAI/litellm）暴露单一 OpenAI 兼容端点，背后路由到 100+
 * 厂商（OpenAI/Anthropic/Gemini/Bedrock/Vertex/Azure/...），故与其它网关型 provider 一样接
 * RagAgent 的 OpenAI 兼容传输层。
 */
public class LiteLLMProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.LITELLM,
                "LiteLLM",
                "Self-hosted LiteLLM proxy: one OpenAI-compatible endpoint to 100+ providers.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.LITELLM_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.LITELLM_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.LITELLM_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 只校验 API key
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "LiteLLM provider");
        }
    }
}
