package com.ragagent.modelruntime.adapter.provider.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.http.LlmTransport;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.modelruntime.adapter.provider.chat.common.ProviderAdapter;
import com.ragagent.modelruntime.adapter.provider.chat.common.ProviderAdapters;
import com.ragagent.modelruntime.adapter.provider.chat.common.ThinkingStrategies;
import com.ragagent.modelruntime.adapter.provider.chat.common.ThinkingStrategy;
import com.ragagent.modelruntime.api.ChatConfig;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.StreamResponse;
import com.ragagent.modelruntime.api.provider.ProviderName;
import com.ragagent.modelruntime.provider.ProviderBaseURLs;
import com.ragagent.modelruntime.provider.ProviderRegistry;
import com.ragagent.modelruntime.stream.QueuedChatStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenAI 兼容 API 的聊天客户端。
 *
 * <p>职责分界：本类只做通用的请求/响应/流式处理，所有厂商特有行为交给
 * {@link ProviderAdapter}（见 {@link ProviderAdapters}），thinking 编码交给
 * {@link ThinkingStrategy}。</p>
 *
 * <p><b>单一出站路径（见 ProviderAdapter 类注释）</b>：请求体统一由 Jackson
 * {@link ObjectNode} 组装后直接 POST。出站流水线固定为：</p>
 * <ol>
 *   <li>{@link #convertMessages} 转消息 → {@code adapter.transformMessages} 改写；</li>
 *   <li>{@link #buildChatCompletionRequest} 组装标准 OpenAI 请求体（含采样参数与完成预算）；</li>
 *   <li>{@code adapter.shapeRequest} 厂商整形；</li>
 *   <li>thinking：{@code extra_config.thinking_control} 覆盖优先，其次 {@code adapter.thinking()}；</li>
 *   <li>{@link PromptCache#applyPromptCacheToJSONBody} 注入缓存字段；</li>
 *   <li>{@code adapter.endpoint} 覆写 URL（空则 {@code <baseUrl>/chat/completions}）；</li>
 *   <li>{@code adapter.auth} 设鉴权头，追加自定义头与缓存亲和头；发请求，流式走 {@link com.ragagent.modelruntime.adapter.provider.chat.common.SseReader SseReader}。</li>
 * </ol>
 *
 * <p><b>两点实现说明</b>：</p>
 * <ol>
 *   <li>Azure OpenAI 的 URL 拼成
 *       {@code <base>/openai/deployments/<model>/chat/completions?api-version=...}
 *       （见 {@link RemoteApiOutbound}），api-version 取
 *       {@code extra_config.api_version}，缺省 {@value #DEFAULT_AZURE_API_VERSION}
 *       （与 openai-go DefaultAzureConfig 的默认值一致）。</li>
 *   <li>流结束（EOF / {@code data: [DONE]}）的终态 answer 带上 {@code finish_reason}
 *       （取 SDK 路径的语义）。</li>
 * </ol>
 *
 * <p>超时：{@link LlmTransport#withLlmTimeout} 只在调用方未给 deadline 时套兜底值。
 * Java 侧把超时施加在请求头阶段（JDK 的 {@code HttpRequest.timeout}），流式响应体读取过程中
 * 不会因 deadline 中断——长流依赖上游自行收尾。</p>
 */
public class RemoteApiChat implements LlmChatClient {

    private static final Logger log = LoggerFactory.getLogger(RemoteApiChat.class);

    static final ObjectMapper MAPPER = JsonMappers.lenient();

    /** extra_config 键：remote_model_name / api_version。 */
    private static final String EXTRA_REMOTE_MODEL_NAME = "remote_model_name";
    private static final String EXTRA_API_VERSION = "api_version";

    /** Azure 缺省 api-version（与 openai-go DefaultAzureConfig 一致）。 */
    static final String DEFAULT_AZURE_API_VERSION = "2023-05-15";

    /** 日志里 data URL 的预览长度与整行上限。 */
    final String modelName;
    private final String modelId;
    private final String baseUrl;
    final String apiKey;
    /** provider 名；未知厂商为 null，调用方需判空。 */
    final ProviderName provider;
    /** 用户在模型配置里指定的自定义 HTTP 头（类 OpenAI Python SDK 的 extra_headers）。 */
    final Map<String, String> customHeaders;
    /** 仅 Azure 使用：URL 上的 api-version。 */
    private final String azureApiVersion;

    /** 承载全部厂商特有行为；非 final 以便测试注入。 */
    private ProviderAdapter adapter;
    /** 来自 extra_config.thinking_control，非 null 时覆盖 adapter.thinking()。 */
    private final ThinkingStrategy thinkingOverride;
    private final RemoteApiOutbound outbound;

    /** 响应解析协作者。 */
    final RemoteApiResponseParser responseParser;

    /** 流式解析协作者。 */
    final RemoteApiStreamParser streamParser;

    /** HTTP 传输协作者。 */
    final RemoteApiHttpClient httpClient;

    /** 出站组装协作者。 */
    /** 模型配置身份（四个协议协作者共享同一实例）。 */
    private final RemoteApiClientContext context;

    final RemoteApiRequestFactory requestFactory;

    /**
     * 校验 baseURL（SSRF）、解析 provider、确定 baseURL 与模型名。
     *
     * <p>配置类问题抛业务码 400（{@link ModelRuntimeCode}）。</p>
     */
    public RemoteApiChat(ChatConfig chatConfig) {
        if (chatConfig == null) {
            throw BizException.of(ModelRuntimeCode.CHAT_CONFIG_REQUIRED, 400);
        }
        String rawBaseUrl = chatConfig.getBaseUrl() == null ? "" : chatConfig.getBaseUrl();
        if (!rawBaseUrl.isEmpty()) {
            try {
                LlmTransport.validateUrlForSsrf(rawBaseUrl);
            } catch (RuntimeException e) {
                log.warn("baseURL SSRF check failed", e);
                throw BizException.of(ModelRuntimeCode.BASE_URL_SSRF_FAILED, 400);
            }
        }

        String rawProvider = chatConfig.getProvider() == null ? "" : chatConfig.getProvider();
        ProviderName providerName = ProviderName.fromValue(rawProvider);
        if (rawProvider.isEmpty()) {
            // provider 名为空串时才从 baseURL 探测；非空但未知的名字保持"未知"（null）
            providerName = ProviderRegistry.detectProvider(rawBaseUrl);
        }

        String resolvedBaseUrl = rawBaseUrl;
        if (resolvedBaseUrl.isEmpty()) {
            if (providerName == ProviderName.DEEPSEEK) {
                resolvedBaseUrl = ProviderBaseURLs.DEEPSEEK_BASE_URL;
            } else if (providerName != ProviderName.AZURE_OPEN_AI) {
                // openai-go DefaultConfig 的默认 BaseURL
                resolvedBaseUrl = ProviderBaseURLs.OPENAI_BASE_URL;
            }
        }

        String modelName = chatConfig.getModelName();
        Map<String, String> extraConfig = chatConfig.getExtraConfig();
        if (extraConfig != null) {
            String override = extraConfig.get(EXTRA_REMOTE_MODEL_NAME);
            if (override != null && !override.trim().isEmpty()) {
                modelName = override.trim();
            }
        }
        this.modelName = modelName;
        this.modelId = chatConfig.getModelId();
        this.baseUrl = ProviderAdapters.trimRightSlash(resolvedBaseUrl);
        this.apiKey = chatConfig.getApiKey();
        this.provider = providerName;
        this.customHeaders = chatConfig.getCustomHeaders();
        this.adapter = ProviderAdapters.resolve(providerName, modelName);
        this.thinkingOverride = ThinkingStrategies.parseThinkingOverride(extraConfig);
        String apiVersion = extraConfig == null ? null : extraConfig.get(EXTRA_API_VERSION);
        this.azureApiVersion = providerName == ProviderName.AZURE_OPEN_AI
                ? (RemoteApiLog.isBlank(apiVersion) ? DEFAULT_AZURE_API_VERSION : apiVersion)
                : null;
        this.context = new RemoteApiClientContext(() -> adapter,
                providerName, this.modelName, this.apiKey, this.customHeaders);
        this.requestFactory = new RemoteApiRequestFactory(context);
        this.httpClient = new RemoteApiHttpClient(context);
        this.streamParser = new RemoteApiStreamParser(context);
        this.responseParser = new RemoteApiResponseParser(context);
        this.outbound = new RemoteApiOutbound(context, requestFactory, provider, baseUrl, modelId, azureApiVersion,
                thinkingOverride);
    }

    /**
     * 薄委托：见 {@link RemoteApiRequestFactory#convertMessages}。
     */
    public List<ChatMessage> convertMessages(List<ChatMessage> messages) {
        return requestFactory.convertMessages(messages);
    }

    /** 薄委托：见 {@link RemoteApiRequestFactory#buildChatCompletionRequest}。 */
    public ObjectNode buildChatCompletionRequest(List<ChatMessage> messages, ChatOptions opts, boolean isStream) {
        return requestFactory.buildChatCompletionRequest(messages, opts, isStream);
    }

    /** 薄委托：见 {@link RemoteApiRequestFactory#shapedRequest}。 */
    public ObjectNode shapedRequest(List<ChatMessage> messages, ChatOptions opts, boolean isStream) {
        return requestFactory.shapedRequest(messages, opts, isStream);
    }

    /** 薄委托：键序归一路线见 {@link RemoteApiBodyCodec}。 */
    static JsonNode byteOrderSorted(JsonNode node) {
        return RemoteApiBodyCodec.byteOrderSorted(node);
    }

    /** 薄委托：传输细节见 {@link RemoteApiHttpClient}。 */
    private HttpResponse<InputStream> sendRequest(RemoteApiOutbound.Outbound out, Duration timeout, boolean isStream) {
        return httpClient.sendRequest(out, timeout, isStream);
    }




    /** 薄委托：出站装配见 {@link RemoteApiOutbound#build}。 */
    RemoteApiOutbound.Outbound buildOutbound(List<ChatMessage> messages, ChatOptions opts,
                                             boolean isStream, String sessionId) {
        return outbound.build(messages, opts, isStream, sessionId);
    }

    // 非流式

    @Override
    public ChatResponse chat(List<ChatMessage> messages, ChatOptions opts) {
        return chat(messages, opts, null, null);
    }

    /**
     * 非流式聊天（带调用方 deadline 与 session ID）。
     *
     * @param callerDeadline 调用方下发的截止时刻；null = 未设置，套用
     *                       {@link LlmTransport#DEFAULT_CHAT_TIMEOUT}
     * @param sessionId      上下文里的 session ID；
     *                       仅在 opts.promptCacheKey 为空时用于 prompt_cache_key
     */
    public ChatResponse chat(List<ChatMessage> messages, ChatOptions opts,
                             Instant callerDeadline, String sessionId) {
        Duration timeout = LlmTransport.withLlmTimeout(callerDeadline, LlmTransport.DEFAULT_CHAT_TIMEOUT);

        RemoteApiOutbound.Outbound out = buildOutbound(messages, opts, false, sessionId);
        HttpResponse<InputStream> resp = sendRequest(out, timeout, false);
        int status = resp.statusCode();
        String raw = RemoteApiHttpClient.readAll(resp.body());
        if (status != 200) {
            String message = RemoteApiHttpClient.statusError(resp, raw);
            // 模型不支持多模态时重试：剥掉图片再发一次
            if (ImageResolver.isMultimodalNotSupportedMessage(message)) {
                log.warn("[LLM Request] Model {} does not support multimodal, retrying without images",
                        modelName);
                out = buildOutbound(ImageResolver.stripImagesFromMessages(messages), opts, false, sessionId);
                resp = sendRequest(out, timeout, false);
                status = resp.statusCode();
                raw = RemoteApiHttpClient.readAll(resp.body());
                if (status != 200) {
                    log.warn("Model provider request failed: {}", RemoteApiHttpClient.statusError(resp, raw));
                    throw BizException.of(ModelRuntimeCode.PROVIDER_REQUEST_FAILED, 500);
                }
            } else {
                log.warn("Model provider request failed: {}", message);
                throw BizException.of(ModelRuntimeCode.PROVIDER_REQUEST_FAILED, 500);
            }
        }

        JsonNode body;
        try {
            body = MAPPER.readTree(raw);
        } catch (IOException e) {
            log.warn("Failed to decode model response", e);
            throw BizException.of(ModelRuntimeCode.RESPONSE_DECODE_FAILED, 500);
        }
        ChatResponse result = parseCompletionResponse(body);
        applyCompletionToolCallMetadata(body, result);
        PromptCache.applyRawPromptCacheUsage(raw, result.getUsage());
        context.logUsage(result.getUsage());
        return result;
    }

    // 流式

    @Override
    public ChatStream chatStream(List<ChatMessage> messages, ChatOptions opts) {
        return chatStream(messages, opts, null, null);
    }

    /**
     * 流式聊天：**先同步建立连接，再返回队列**——建立阶段的错误直接抛出；
     * 进入流之后的错误通过流内的 ERROR 型 {@link StreamResponse} 传递。
     *
     * <p>消费者以 {@code done=true} 的元素作为流结束标记（队列不关闭）。</p>
     */
    public ChatStream chatStream(List<ChatMessage> messages, ChatOptions opts,
                                 Instant callerDeadline, String sessionId) {
        Duration timeout = LlmTransport.withLlmTimeout(callerDeadline, LlmTransport.DEFAULT_STREAM_TIMEOUT);

        RemoteApiOutbound.Outbound out = buildOutbound(messages, opts, true, sessionId);
        HttpResponse<InputStream> resp = sendRequest(out, timeout, true);
        int status = resp.statusCode();
        if (status != 200) {
            String message = RemoteApiHttpClient.statusError(resp, RemoteApiHttpClient.readAll(resp.body()));
            if (ImageResolver.isMultimodalNotSupportedMessage(message)) {
                log.warn("[LLM Stream] Model {} does not support multimodal, retrying without images",
                        modelName);
                out = buildOutbound(ImageResolver.stripImagesFromMessages(messages), opts, true, sessionId);
                resp = sendRequest(out, timeout, true);
                status = resp.statusCode();
                if (status != 200) {
                    log.warn("Model provider stream failed: {}", RemoteApiHttpClient.statusError(resp, RemoteApiHttpClient.readAll(resp.body())));
                    throw BizException.of(ModelRuntimeCode.PROVIDER_REQUEST_FAILED, 500);
                }
            } else {
                log.warn("Model provider stream failed: {}", message);
                throw BizException.of(ModelRuntimeCode.PROVIDER_REQUEST_FAILED, 500);
            }
        }

        InputStream body = resp.body();
        // 返回带 close 的句柄——关闭时把 provider 连接关掉，读取循环随之中止
        // （"停止消费"不再等于"模型继续跑"）。
        QueuedChatStream streamChan = new QueuedChatStream(() -> closeBodyQuietly(body));
        boolean rawPath = out.rawPath();
        Thread.ofVirtual().name("llm-stream-" + modelName)
                .start(() -> processRawHttpStream(body, streamChan, rawPath));
        return streamChan;
    }

    /** 关连接是尽力而为：关失败只记日志（流已在取消/收尾路径上）。 */
    private void closeBodyQuietly(InputStream body) {
        try {
            body.close();
        } catch (IOException e) {
            log.debug("[LLM Stream] close body failed for model={}", modelName, e);
        }
    }

    /** 薄委托：SSE 消费循环见 {@link RemoteApiStreamParser#processRawHttpStream}。 */
    void processRawHttpStream(InputStream input, BlockingQueue<StreamResponse> streamChan,
                              boolean rawPath) {
        streamParser.processRawHttpStream(input, streamChan, rawPath);
    }

    /** 薄委托：delta 逐块产出顺序见 {@link RemoteApiStreamParser#processStreamDelta}。 */
    void processStreamDelta(JsonNode choice, OpenAiStreamState state,
                            BlockingQueue<StreamResponse> streamChan, String reasoningContent)
            throws InterruptedException {
        streamParser.processStreamDelta(choice, state, streamChan, reasoningContent);
    }

    /** 薄委托：见 {@link RemoteApiStreamParser#applyStreamToolCallMetadata}。 */
    void applyStreamToolCallMetadata(JsonNode chunk, OpenAiStreamState state) {
        streamParser.applyStreamToolCallMetadata(chunk, state);
    }
    /** 薄委托：见 {@link RemoteApiResponseParser#parseCompletionResponse}。 */
    ChatResponse parseCompletionResponse(JsonNode resp) {
        return responseParser.parseCompletionResponse(resp);
    }

    /** 薄委托：见 {@link RemoteApiResponseParser#applyCompletionToolCallMetadata}。 */
    void applyCompletionToolCallMetadata(JsonNode body, ChatResponse result) {
        responseParser.applyCompletionToolCallMetadata(body, result);
    }

    /** 薄委托：见 {@link RemoteApiResponseParser#removeThinkingContent}。 */
    static String removeThinkingContent(String content) {
        return RemoteApiResponseParser.removeThinkingContent(content);
    }
    // 日志与访问器



    @Override
    public String getModelName() {
        return modelName;
    }

    @Override
    public String getModelId() {
        return modelId;
    }







    /** 薄委托：日志整形见 {@link RemoteApiLog#compact}。 */
    static String compactForLog(String raw) {
        return RemoteApiLog.compact(raw);
    }





    /** 测试用：替换适配器。 */
    void setAdapter(ProviderAdapter adapter) {
        this.adapter = adapter;
    }




}
