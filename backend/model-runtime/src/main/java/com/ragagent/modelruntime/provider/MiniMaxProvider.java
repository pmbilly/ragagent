package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * MiniMax。
 * 默认 URL 用国内版（MiniMaxCNBaseURL），国际版常量另有其名（见 ProviderBaseURLs）。
 */
public class MiniMaxProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.MINIMAX,
                "MiniMax",
                "MiniMax-M3, MiniMax-M2.7, MiniMax-M2.7-highspeed, etc.",
                Map.of(ModelType.KNOWLEDGE_QA, ProviderBaseURLs.MINIMAX_CN_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "MiniMax provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
