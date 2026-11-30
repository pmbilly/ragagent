package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 原生 Anthropic Messages API 的厂商元数据。
 */
public class AnthropicProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.ANTHROPIC,
                "Anthropic",
                "Claude models via native Anthropic Messages API",
                Map.of(ModelType.KNOWLEDGE_QA, ProviderBaseURLs.ANTHROPIC_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Anthropic provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
