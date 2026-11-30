package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * 仅 Embedding/Rerank，无 Chat。
 */
public class JinaProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.JINA,
                "Jina",
                "jina-clip-v1, jina-embeddings-v2-base-zh, etc.",
                Map.of(
                        ModelType.EMBEDDING, ProviderBaseURLs.JINA_BASE_URL,
                        ModelType.RERANK, ProviderBaseURLs.JINA_BASE_URL),
                List.of(ModelType.EMBEDDING, ModelType.RERANK),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        // 只校验 API key（不校验 base URL / model name）
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Jina AI provider");
        }
    }
}
