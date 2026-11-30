package com.ragagent.modelruntime.provider;

import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ModelType;
import com.ragagent.modelruntime.api.provider.ProviderInfo;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.List;
import java.util.Map;

/**
 * Google Gemini。
 * Chat 走 OpenAI 兼容端点，Embedding 走原生 Gemini API（两个 URL 不同，勿混）。
 */
public class GeminiProvider implements Provider {

    @Override
    public ProviderInfo info() {
        return ProviderInfo.of(
                ProviderName.GEMINI,
                "Google Gemini",
                "gemini-3-flash-preview, gemini-2.5-pro, gemini-embedding-2, etc.",
                Map.of(
                        ModelType.KNOWLEDGE_QA, ProviderBaseURLs.GEMINI_OPENAI_COMPAT_BASE_URL,
                        ModelType.EMBEDDING, ProviderBaseURLs.GEMINI_BASE_URL),
                List.of(ModelType.KNOWLEDGE_QA, ModelType.EMBEDDING),
                true);
    }

    @Override
    public void validateConfig(Config config) {
        if (config.apiKey().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.API_KEY_REQUIRED, 400, "Google Gemini provider");
        }
        if (config.modelName().isEmpty()) {
            throw BizException.of(ModelRuntimeCode.MODEL_NAME_REQUIRED, 400);
        }
    }
}
