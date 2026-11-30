package com.ragagent.modelruntime.adapter.provider.chat.anthropic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.http.LlmTransport;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.adapter.provider.chat.PromptCache;
import com.ragagent.modelruntime.api.ChatConfig;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.StreamResponse;
import com.ragagent.modelruntime.provider.ProviderBaseURLs;
import com.ragagent.modelruntime.stream.QueuedChatStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Anthropic Messages API 客户端。
 *
 * <p><b>与 OpenAI 路径的四处关键差异</b>：</p>
 * <ol>
 *   <li>{@code max_tokens} <b>硬编码默认 1024</b>，
 *       只有调用方给了补全预算（&gt;0）才覆盖——OpenAI 路径不带默认值；</li>
 *   <li>system 抽成<b>顶层字段</b>（string 或 {@code [{text, cache_control}]}），
 *       不留在 messages 里；</li>
 *   <li>鉴权走 {@code x-api-key} + {@code anthropic-version}，不是 Bearer；</li>
 *   <li>prompt 缓存用 content 上的 {@code cache_control} 断点（走
 *       {@link PromptCache#cacheControlFor}，与 Aliyun 同策略）。</li>
 * </ol>
 *
 * <p>usage 归一化：{@code input_tokens + cache_read_input_tokens + cache_creation_input_tokens}
 * = promptTokens；流式下多次上报按 {@code max()} 合并（不是累加）。</p>
 *
 * <p>错误处理：统一抛 {@link IllegalStateException}，消息前缀形如
 * "send request: "、"API request failed with status %d: "。</p>
 */
public class AnthropicChat implements LlmChatClient {

    private static final Logger log = LoggerFactory.getLogger(AnthropicChat.class);

    /** anthropic-version 请求头的取值。 */
    public static final String ANTHROPIC_VERSION = "2023-06-01";

    /**
     * max_tokens 默认值。<b>这是 Anthropic 路径独有的默认值</b>，别跟 OpenAI 路径对齐成"不发"。
     */
    public static final int DEFAULT_MAX_TOKENS = 1024;

    /** 不允许被自定义头覆盖的凭据/协议头名单。 */
    private static final Set<String> RESERVED_HEADERS = Set.of(
            "authorization", "api-key", "x-api-key", "x-goog-api-key", "content-type",
            "content-length", "accept-encoding", "host", "connection", "transfer-encoding");

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final String modelName;
    private final String modelId;
    private final String baseUrl;
    private final String apiKey;
    private final Map<String, String> customHeaders;

    /**
     * 构造：baseURL 先过 SSRF 校验，API key 必填，
     * 空 baseURL 回退到厂商默认（{@code https://api.anthropic.com/v1}）。
     */
    public AnthropicChat(ChatConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("Anthropic provider: config is required");
        }
        String rawBaseUrl = config.getBaseUrl() == null ? "" : config.getBaseUrl();
        if (!rawBaseUrl.isEmpty()) {
            try {
                LlmTransport.validateUrlForSsrf(rawBaseUrl);
            } catch (RuntimeException e) {
                throw new IllegalStateException("baseURL SSRF check failed: " + e.getMessage(), e);
            }
        }
        if (config.getApiKey() == null || config.getApiKey().isBlank()) {
            throw new IllegalStateException("Anthropic provider: API key is required");
        }
        String normalized = trimTrailingSlashes(rawBaseUrl);
        this.baseUrl = normalized.isEmpty() ? ProviderBaseURLs.ANTHROPIC_BASE_URL : normalized;
        this.modelName = config.getModelName();
        this.modelId = config.getModelId();
        this.apiKey = config.getApiKey();
        this.customHeaders = config.getCustomHeaders();
    }

    // 对外接口

    /** 非流式（但服务端可能仍回 SSE，本方法两者都吃）。 */
    @Override
    public ChatResponse chat(List<ChatMessage> messages, ChatOptions options) {
        AnthropicRequest request = buildRequest(messages, options);
        byte[] jsonData = serialize(request);

        Duration timeout = LlmTransport.withLlmTimeout(null, LlmTransport.DEFAULT_CHAT_TIMEOUT);
        String endpoint = endpoint();
        try {
            LlmTransport.validateUrlForSsrf(endpoint);
        } catch (RuntimeException e) {
            throw new IllegalStateException("endpoint SSRF check failed: " + e.getMessage(), e);
        }

        HttpRequest.Builder builder = newRequestBuilder(endpoint, timeout);
        builder.header("Content-Type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION);
        // 自定义头在标准头之后，非保留头同名覆盖
        applyCustomHeaders(builder, customHeaders);
        HttpResponse<InputStream> resp = send(builder.POST(HttpRequest.BodyPublishers.ofByteArray(jsonData)).build());
        byte[] body = readBody(resp);
        String contentType = headerValue(resp, "Content-Type").toLowerCase(Locale.ROOT);
        int status = resp.statusCode();

        if (contentType.contains("text/event-stream")) {
            ChatResponse chatResp = parseAnthropicSse(new ByteArrayInputStream(body));
            if (status < 200 || status >= 300) {
                throw new IllegalStateException(
                        "API request failed with status " + status + ": " + chatResp.getContent());
            }
            logUsage(chatResp.getUsage());
            return chatResp;
        }

        AnthropicResponse chatResp;
        try {
            chatResp = MAPPER.readValue(body, AnthropicResponse.class);
        } catch (IOException e) {
            throw new IllegalStateException("decode response: " + e.getMessage(), e);
        }
        if (status < 200 || status >= 300) {
            if (chatResp.getError() != null && chatResp.getError().getMessage() != null
                    && !chatResp.getError().getMessage().isEmpty()) {
                throw new IllegalStateException(
                        "API request failed with status " + status + ": " + chatResp.getError().getMessage());
            }
            throw new IllegalStateException(
                    "API request failed with status " + status + ": " + new String(body, StandardCharsets.UTF_8));
        }

        ChatResponse result = parseResponse(chatResp);
        logUsage(result.getUsage());
        return result;
    }

    /**
     * <b>先同步建立连接</b>（建立阶段失败直接抛），
     * 再返回由虚拟线程填充的响应队列。队列以 done=true 的元素收尾。
     */
    @Override
    public ChatStream chatStream(List<ChatMessage> messages, ChatOptions options) {
        AnthropicRequest request = buildRequest(messages, options);
        request.setStream(true);
        byte[] jsonData = serialize(request);

        String endpoint = endpoint();
        try {
            LlmTransport.validateUrlForSsrf(endpoint);
        } catch (RuntimeException e) {
            throw new IllegalStateException("endpoint SSRF check failed: " + e.getMessage(), e);
        }

        // 流式不套兜底超时（超时由调用方的 deadline/取消控制）
        HttpRequest.Builder builder = newRequestBuilder(endpoint, null);
        builder.header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION);
        applyCustomHeaders(builder, customHeaders);
        HttpResponse<InputStream> resp = send(builder.POST(HttpRequest.BodyPublishers.ofByteArray(jsonData)).build());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            byte[] body = readBody(resp);
            throw new IllegalStateException("API request failed with status " + resp.statusCode()
                    + ": " + new String(body, StandardCharsets.UTF_8));
        }

        InputStream streamBody = resp.body();
        // 句柄可关闭——关闭即关连接（读取循环立刻退出），取消不必再等 provider 自己收尾。
        QueuedChatStream streamQueue = new QueuedChatStream(() -> {
            try {
                streamBody.close();
            } catch (IOException e) {
                log.debug("[anthropic-stream] close body failed", e);
            }
        });
        String model = modelName;
        Thread.ofVirtual().name("anthropic-chat-stream").start(() -> {
            try (streamBody) {
                processAnthropicStream(streamBody, model, streamQueue);
            } catch (IOException e) {
                log.warn("[anthropic-stream] close failed", e);
            }
        });
        return streamQueue;
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    @Override
    public String getModelId() {
        return modelId;
    }

    // endpoint 拼接

    /**
     * <b>三种形态</b>——
     * 已是 {@code /messages} 结尾 → 直接用；{@code /v1} 或 {@code /v1beta} 结尾 → 补
     * {@code /messages}；其余 → 补 {@code /v1/messages}。
     */
    public String endpoint() {
        String base = trimTrailingSlashes(baseUrl);
        if (isAnthropicMessagesEndpoint(base)) {
            return base;
        }
        if (isAnthropicVersionedBaseUrl(base)) {
            return base + "/messages";
        }
        return base + "/v1/messages";
    }

    /** URL 解析失败一律 false。 */
    static boolean isAnthropicMessagesEndpoint(String baseUrl) {
        String path = urlPath(baseUrl);
        return path != null && path.endsWith("/messages");
    }

    /** {@code /v1} 或 {@code /v1beta} 结尾。 */
    static boolean isAnthropicVersionedBaseUrl(String baseUrl) {
        String path = urlPath(baseUrl);
        return path != null && (path.endsWith("/v1") || path.endsWith("/v1beta"));
    }

    /**
     * 取 URL 的 path 并去掉尾部斜杠；解析不出来返回 null。
     */
    private static String urlPath(String baseUrl) {
        if (baseUrl == null) {
            return null;
        }
        try {
            String path = new URI(baseUrl).getPath();
            return path == null ? "" : trimTrailingSlashes(path);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    // 请求体构造

    /**
     * 构造 Anthropic 请求体。
     *
     * <p>system / messages 的三种形态（CacheRetention 决定）：</p>
     * <ul>
     *   <li>NONE：{@code system: "文本"} + 最后一条消息保持纯字符串——<b>不打断点</b>；</li>
     *   <li>否则：system 升格为 {@code [{type,text,cache_control}]}，且<b>最后一条消息若内容是
     *       非空字符串，也升格成内容块</b>（尾断点），TTL 固定 "1h"。</li>
     * </ul>
     */
    public AnthropicRequest buildRequest(List<ChatMessage> messages, ChatOptions opts) {
        return AnthropicRequestWriter.write(messages, opts, modelName);
    }

    // 非流式解析

    /** 解析非流式响应。 */
    public ChatResponse parseResponse(AnthropicResponse resp) {
        return AnthropicToolDecoder.decodeResponse(resp);
    }

    static ChatResponse parseAnthropicSse(InputStream reader) {
        return AnthropicStreamReader.parseSse(reader);
    }

    static void processAnthropicStream(InputStream body, String model,
            BlockingQueue<StreamResponse> streamQueue) {
        AnthropicStreamReader.process(body, model, streamQueue);
    }

    // HTTP 细节

    /** 建 builder（只带超时，头部顺序由调用方拼：标准头 → 自定义头）。 */
    private static HttpRequest.Builder newRequestBuilder(String endpoint, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint));
        if (timeout != null) {
            builder.timeout(timeout);
        }
        return builder;
    }

    /**
     * 跳过保留头（否则会破坏鉴权/签名），其余同名覆盖。JDK 的 HttpClient 对
     * Connection/Content-Length/Expect/Host/Upgrade 等头部直接抛
     * IllegalArgumentException，漏网的（Expect/Upgrade）按"发不出去"处理，记 debug 日志。
     */
    static void applyCustomHeaders(HttpRequest.Builder builder, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String name = entry.getKey() == null ? "" : entry.getKey().strip();
            if (name.isEmpty() || RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            try {
                builder.setHeader(name, entry.getValue());
            } catch (IllegalArgumentException e) {
                log.debug("[anthropic] custom header {} rejected by JDK http client", name, e);
            }
        }
    }

    private static HttpResponse<InputStream> send(HttpRequest request) {
        try {
            return LlmTransport.send(request);
        } catch (IOException e) {
            // getMessage() 可能为 null（如 EOFException），兜底用异常类名。
            throw new IllegalStateException("send request: " + ioDetail(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("send request: " + ioDetail(e), e);
        }
    }

    private static String ioDetail(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static byte[] readBody(HttpResponse<InputStream> resp) {
        try (InputStream body = resp.body()) {
            return body.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("read response: " + e.getMessage(), e);
        }
    }

    private static String headerValue(HttpResponse<?> resp, String name) {
        return resp.headers().firstValue(name).orElse("");
    }

    static byte[] serialize(AnthropicRequest request) {
        try {
            return MAPPER.writeValueAsBytes(request);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("marshal request: " + e.getMessage(), e);
        }
    }

    static String trimTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private void logUsage(TokenUsage usage) {
        AnthropicUsage.log(modelName, usage);
    }


}
