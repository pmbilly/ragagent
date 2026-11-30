package com.ragagent.modelruntime.adapter.provider.chat;

import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.adapter.provider.chat.common.ProviderAdapter;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RemoteApi 客户端的模型配置身份：provider / model / 凭据 / 自定义头，与
 * 可替换的 provider adapter（经 supplier 取当前值——测试会在构造后替换 adapter）。
 *
 * <p>按模型配置构造、随宿主生命周期；不跨租户共享，也不做成全局单例。
 * usage 记录是同一配置实例的共享能力，记录时点由调用方决定。</p>
 */
final class RemoteApiClientContext {

    private static final Logger log = LoggerFactory.getLogger(RemoteApiClientContext.class);

    private final Supplier<ProviderAdapter> adapterSupplier;
    final ProviderName provider;
    final String modelName;
    final String apiKey;
    final Map<String, String> customHeaders;

    RemoteApiClientContext(Supplier<ProviderAdapter> adapterSupplier, ProviderName provider,
                           String modelName, String apiKey, Map<String, String> customHeaders) {
        this.adapterSupplier = adapterSupplier;
        this.provider = provider;
        this.modelName = modelName;
        this.apiKey = apiKey;
        this.customHeaders = customHeaders;
    }

    ProviderAdapter adapter() {
        return adapterSupplier.get();
    }

    void logUsage(TokenUsage usage) {
        if (usage == null) {
            return;
        }
        log.info("[LLM Usage] model={}, prompt_tokens={}, completion_tokens={}, total_tokens={}, "
                        + "cached_tokens={}, cache_read_tokens={}, cache_write_tokens={}, "
                        + "cache_miss_tokens={}, cache_hit_rate={}%, cache_reported={}, cache_status={}",
                modelName, usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens(),
                usage.getCachedTokens(), usage.getCacheReadTokens(), usage.getCacheWriteTokens(),
                usage.getCacheMissTokens(), String.format(Locale.ROOT, "%.1f", usage.promptCacheHitRate()),
                usage.isCacheReported(), usage.getCacheStatus() == null ? "" : usage.getCacheStatus().value());
    }
}
