package com.ragagent.modelruntime.adapter.provider.chat.anthropic;

import com.ragagent.modelruntime.adapter.provider.chat.PromptCache;
import com.ragagent.modelruntime.api.CacheRetention;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import java.util.ArrayList;
import java.util.List;

/**
 * Anthropic Messages 请求体装配：system/messages 的三形态与缓存断点。
 */
final class AnthropicRequestWriter {

    private AnthropicRequestWriter() {
    }

    static AnthropicRequest write(List<ChatMessage> messages, ChatOptions opts, String model) {
        AnthropicRequest req = new AnthropicRequest();
        req.setModel(model);
        req.setMaxTokens(AnthropicChat.DEFAULT_MAX_TOKENS);
        req.setMessages(new ArrayList<>());

        if (opts != null) {
            int budget = opts.completionBudget();
            if (budget > 0) {
                req.setMaxTokens(budget);
            }
            if (opts.getTemperature() > 0) {
                req.setTemperature(opts.getTemperature());
            }
            if (opts.getTopP() > 0) {
                req.setTopP(opts.getTopP());
            }
        }

        AnthropicMessages.toolOptions(req, opts);
        AnthropicMessages.Converted converted = AnthropicMessages.messages(messages);
        req.setMessages(converted.messages());

        String systemText = String.join("\n\n", converted.system());
        CacheRetention retention = PromptCache.resolveCacheRetention(opts);
        AnthropicCacheControl marker = AnthropicCacheControl.from(PromptCache.cacheControlFor(retention, "1h"));
        if (marker == null) {
            // system 只要被赋过值（哪怕是空串）就照发 "system":""
            req.setSystem(systemText);
            return req;
        }
        if (!systemText.isEmpty()) {
            AnthropicContentBlock block = AnthropicContentBlock.text(systemText);
            block.setCacheControl(marker);
            req.setSystem(List.of(block));
        }
        if (!req.getMessages().isEmpty()) {
            AnthropicMessage last = req.getMessages().get(req.getMessages().size() - 1);
            if (last.getContent() instanceof String text && !text.isEmpty()) {
                AnthropicContentBlock block = AnthropicContentBlock.text(text);
                block.setCacheControl(marker);
                last.setContent(List.of(block));
            }
        }
        return req;
    }

}
