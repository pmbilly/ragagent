package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 百度千帆。
 */
public class QianfanProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.QIANFAN,
                "百度千帆 Baidu Cloud",
                "ernie-5.0-thinking-preview, embedding-v1, bce-reranker-base, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.QIANFAN_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.QIANFAN_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.QIANFAN_BASE_URL,
                        ModelType.VLLM, ProviderBaseURLs.QIANFAN_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK, ModelType.VLLM),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 校验顺序：baseURL → API key → model name
        if (config.baseUrl().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.BASE_URL_REQUIRED, 400, "Qianfan provider");
        }
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Qianfan provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
