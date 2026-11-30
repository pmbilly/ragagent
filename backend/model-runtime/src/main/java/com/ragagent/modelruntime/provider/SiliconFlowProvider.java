package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 硅基流动。
 */
public class SiliconFlowProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.SILICONFLOW,
                "硅基流动 SiliconFlow",
                "deepseek-ai/DeepSeek-V3.1, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.SILICONFLOW_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.SILICONFLOW_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.SILICONFLOW_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.SILICONFLOW_BASE_URL,
                        ModelType.ASR, ProviderBaseURLs.SILICONFLOW_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK,
                        ModelType.VLLM, ModelType.ASR),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 只校验 API key
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "SiliconFlow provider");
        }
    }
}
