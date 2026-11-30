package com.ragagent.modelruntime.adapter.provider.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.adapter.provider.chat.common.ThinkingStrategy;
import com.ragagent.modelruntime.api.CacheRetention;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.provider.ProviderName;
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RemoteApi 的出站请求装配：body + endpoint + 缓存策略（适配器与 thinking 的唯一交汇点）。
 */
final class RemoteApiOutbound {

    private static final Logger log = LoggerFactory.getLogger(RemoteApiOutbound.class);

    private final RemoteApiClientContext context;
    private final RemoteApiRequestFactory requestFactory;
    private final ProviderName provider;
    private final String baseUrl;
    private final String modelId;
    private final String azureApiVersion;
    private final ThinkingStrategy thinkingOverride;

    RemoteApiOutbound(RemoteApiClientContext context, RemoteApiRequestFactory requestFactory,
                      ProviderName provider, String baseUrl, String modelId, String azureApiVersion,
                      ThinkingStrategy thinkingOverride) {
        this.context = context;
        this.requestFactory = requestFactory;
        this.provider = provider;
        this.baseUrl = baseUrl;
        this.modelId = modelId;
        this.azureApiVersion = azureApiVersion;
        this.thinkingOverride = thinkingOverride;
    }

    /** 组装最终出站请求（body + endpoint + 缓存策略）。 */
    Outbound build(List<ChatMessage> messages, ChatOptions opts, boolean isStream, String sessionId) {
        ObjectNode body = requestFactory.shapedRequest(messages, opts, isStream);

        ThinkingStrategy thinking = thinkingOverride != null
                ? thinkingOverride : context.adapter().thinking();
        boolean thinkingEmitted = thinking.apply(body, opts, isStream);

        CacheRetention retention = PromptCache.resolveCacheRetention(opts);
        PromptCache.Policy policy = PromptCache.promptCachePolicyFor(provider, baseUrl);
        boolean cacheRewritten = PromptCache.applyPromptCacheToJSONBody(
                body, policy, PromptCache.promptCacheSessionId(sessionId, opts), retention);

        String adapterEndpoint = context.adapter().endpoint(baseUrl, modelId, isStream);
        boolean rawPath = thinkingEmitted || cacheRewritten
                || (adapterEndpoint != null && !adapterEndpoint.isEmpty());
        String endpoint = resolveEndpoint(adapterEndpoint);
        return new Outbound(body, endpoint, policy, sessionId, rawPath, cacheRewritten);
    }

    private String resolveEndpoint(String adapterEndpoint) {
        if (adapterEndpoint != null && !adapterEndpoint.isEmpty()) {
            return adapterEndpoint;
        }
        if (provider == ProviderName.AZURE_OPEN_AI) {
            return baseUrl + "/openai/deployments/" + modelId
                    + "/chat/completions?api-version=" + azureApiVersion;
        }
        return baseUrl + "/chat/completions";
    }

    /** 出站请求（body + endpoint + 缓存策略 + 会话 + 路径标记）。 */
    record Outbound(ObjectNode body, String endpoint, PromptCache.Policy policy, String sessionId,
                    boolean rawPath, boolean cacheRewritten) {

        byte[] bodyBytes() {
            try {
                return RemoteApiBodyCodec.REQUEST_BODY_JSON.writeValueAsBytes(
                        cacheRewritten ? RemoteApiBodyCodec.byteOrderSorted(body)
                                : RemoteApiBodyCodec.structSorted(body));
            } catch (IOException e) {
                log.warn("Failed to marshal model request", e);
                throw BizException.of(ModelRuntimeCode.REQUEST_MARSHAL_FAILED, 500);
            }
        }
    }
}
