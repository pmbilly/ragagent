package com.ragagent.modelruntime.adapter.provider.chat.anthropic;

import com.ragagent.framework.stream.TokenUsage;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Anthropic 用量合并与标准日志行（message_start/message_delta 重复上报的合并语义）。
 */
final class AnthropicUsage {

    private static final Logger log = LoggerFactory.getLogger(AnthropicUsage.class);

    private AnthropicUsage() {
    }

    /** 标准用量日志行。 */
    static void log(String model, TokenUsage usage) {
        if (usage == null || !log.isInfoEnabled()) {
            return;
        }
        log.info("[LLM Usage] model={}, prompt_tokens={}, completion_tokens={}, total_tokens={}, "
                        + "cache_read_tokens={}, cache_write_tokens={}, cache_miss_tokens={}, "
                        + "cache_hit_rate={}%, cache_reported={}, cache_status={}",
                model, usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens(),
                usage.getCacheReadTokens(), usage.getCacheWriteTokens(), usage.getCacheMissTokens(),
                String.format(Locale.ROOT, "%.1f", usage.promptCacheHitRate()),
                usage.isCacheReported(), usage.getCacheStatus());
    }

    /** 缓存读写计数与"是否上报过"标记的合并结果。 */
    static record CacheCounters(int read, int write, boolean reported) {
    }

    /**
     * 缓存计数按 max() 合并，reported 取 OR
     * （<b>任一</b>上报过就算上报过——null 与 0 的区别在这里兑现）。
     */
    static CacheCounters mergeCacheCounters(int currentRead, int currentWrite, boolean currentReported,
                                                     Integer cacheRead, Integer cacheWrite) {
        int read = currentRead;
        int write = currentWrite;
        boolean reported = currentReported || cacheRead != null || cacheWrite != null;
        if (cacheRead != null) {
            read = Math.max(read, cacheRead);
        }
        if (cacheWrite != null) {
            write = Math.max(write, cacheWrite);
        }
        return new CacheCounters(read, write, reported);
    }

    /**
     * 流式下的增量合并。
     *
     * <p><b>不是简单累加</b>：promptTokens 由"已见的最大未缓存输入 + 合并后的缓存读写"重算，
     * completionTokens 取 max——因为同一份用量会在 message_start 与 message_delta 里各报一次。</p>
     */
    static TokenUsage mergeUsage(TokenUsage current, int inputTokens, int outputTokens,
                                          Integer cacheRead, Integer cacheWrite) {
        if (current == null) {
            current = new TokenUsage();
        }
        CacheCounters merged = mergeCacheCounters(
                current.getCacheReadTokens(), current.getCacheWriteTokens(), current.isCacheReported(),
                cacheRead, cacheWrite);
        int read = merged.read();
        int write = merged.write();

        int uncachedInput = Math.max(0,
                current.getPromptTokens() - current.getCacheReadTokens() - current.getCacheWriteTokens());
        uncachedInput = Math.max(uncachedInput, inputTokens);

        int promptTokens = uncachedInput + read + write;
        int completionTokens = Math.max(current.getCompletionTokens(), outputTokens);
        current.setPromptTokens(promptTokens);
        current.setCompletionTokens(completionTokens);
        current.setTotalTokens(promptTokens + completionTokens);
        current.setPromptCacheUsage(read, write, Math.max(0, promptTokens - read), merged.reported());
        return current;
    }

}
