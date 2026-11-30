package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 通用 OpenAI 兼容接口。
 * DefaultURLs 为空 map（需要用户自行配置填写），RequiresAuth=false（可能需要也可能不需要）。
 */
public class GenericProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.GENERIC,
                "自定义 (OpenAI兼容接口)",
                "Generic API endpoint (OpenAI-compatible)",
                Map.of(),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING, ModelType.RERANK,
                        ModelType.VLLM, ModelType.ASR),
                false);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.baseUrl().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.BASE_URL_REQUIRED, 400, "generic provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
