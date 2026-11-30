package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 美团 LongCat AI。
 */
public class LongCatProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.LONGCAT,
                "LongCat AI",
                "LongCat-Flash-Chat, LongCat-Flash-Thinking, etc.",
                Map.of(ModelType.KNOWLEDGE_QA, ProviderBaseURLs.LONGCAT_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 校验顺序：baseURL → API key → model name
        if (config.baseUrl().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.BASE_URL_REQUIRED, 400, "LongCat provider");
        }
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "LongCat provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
