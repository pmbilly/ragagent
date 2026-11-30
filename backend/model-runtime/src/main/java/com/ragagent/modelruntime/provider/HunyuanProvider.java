package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 腾讯混元，OpenAI 兼容模式。
 */
public class HunyuanProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.HUNYUAN,
                "腾讯混元 Hunyuan",
                "hunyuan-pro, hunyuan-standard, hunyuan-embedding, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.HUNYUAN_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.HUNYUAN_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Hunyuan provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
