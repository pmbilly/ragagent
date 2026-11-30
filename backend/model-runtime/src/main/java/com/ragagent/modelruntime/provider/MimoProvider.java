package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 小米 Mimo。
 */
public class MimoProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.MIMO,
                "小米 MiMo",
                "mimo-v2-flash",
                Map.of(ModelType.KNOWLEDGE_QA, ProviderBaseURLs.MIMO_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Mimo provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
