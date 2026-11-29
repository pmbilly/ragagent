package com.ragagent.session.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantConfigLookup.TenantStorageView;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.EmitterSseSink;
import com.ragagent.framework.web.SseContract;
import com.ragagent.framework.web.SseEndpoints;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import com.ragagent.llm.api.ResponseType;
import com.ragagent.modelruntime.stream.StreamBatch;
import com.ragagent.modelruntime.stream.StreamEvent;
import com.ragagent.modelruntime.stream.StreamManager;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.service.TurnLifecycle;
import com.ragagent.session.service.sse.JsonSseFrameSink;
import com.ragagent.session.service.sse.StreamEventEmitter;
import com.ragagent.session.support.MessageNotFoundException;
import com.ragagent.session.support.SessionNotFoundException;
import com.ragagent.storage.support.FileResolverFactory;
import com.ragagent.storage.support.FileUrlPort;
import com.ragagent.storage.support.Mode;
import com.ragagent.storage.support.PublicModeForbiddenException;
import com.ragagent.storage.support.ResourceModeException;
import com.ragagent.storage.support.ResourceUrlMode;
import com.ragagent.storage.support.Rewriter;
import com.ragagent.storage.support.StorageBackendResolver;
import com.ragagent.storage.support.StreamRewriter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 继续接收活跃流。
 *
 * <p>路由：{@code GET /api/v1/sessions/continue-stream/:session_id?message_id=…}，
 * Viewer 角色 + API-Key 的 chat 能力（full-access）。</p>
 *
 * <h2>流程（顺序有意义，步骤先后不可调换）</h2>
 * <ol>
 *   <li>取 session_id（路径）与 message_id（查询），各自做日志消毒；</li>
 *   <li><b>先解析 {@code resource_urls}</b>——必须在写任何 SSE 头之前，
 *       这样非法的取值还能落成普通 400 JSON；</li>
 *   <li>{@code GetSession}——不存在 404，其它 500；</li>
 *   <li>{@code GetMessage}——会话不可见 404、消息不存在 404（文案是
 *       {@code "record not found"}）、其它 500；</li>
 *   <li>从 offset 0 读事件；**一个都没有就 404**；</li>
 *   <li>设 SSE 头，回放全部事件；若其中已有 {@code complete} 就直接收尾返回；</li>
 *   <li>否则进入 100ms 轮询，直到收到 {@code complete} 或客户端断开。</li>
 * </ol>
 *
 * <h2>⚠️ 客户端断开检测的局限</h2>
 * <p>阻塞式 Servlet 拿不到连接断开的即时通知（要拿到得走 {@code AsyncContext} + 容器钩子，
 * 而那条路要求过滤器链声明 {@code asyncSupported}，风险高于收益）。
 * 这里改用<b>写失败</b>检测：{@link JsonSseFrameSink#write} 抛 {@link IOException}
 * 即视为断开。</p>
 * <p>后果是<b>延迟</b>而非<b>错误</b>：客户端在流中途断线时，要等下一次有事件可写
 * 才会发现（活跃生成下就是下一个分片，亚秒级）；只有"流完全停滞"这种情形会多挂一会儿。
 * 差异有界且方向安全。</p>
 */
@RestController
@ApiResult
@Tag(name = "Session")
public class SessionStreamController {

    private static final Logger log = LoggerFactory.getLogger(SessionStreamController.class);

    /** 轮询间隔（毫秒）。 */
    private static final long POLL_INTERVAL_MILLIS = 100L;

    /** 单次续传连接的最长存活时间；与 stop watcher 的 2 小时一致。 */
    private static final long MAX_STREAM_DURATION_MILLIS = 2 * 60 * 60 * 1000L;

    private final SessionService sessionService;
    private final MessageService messageService;
    private final StreamManager streamManager;
    private final StreamEventEmitter emitter;
    private final FileUrlPort fileService;
    private final StorageBackendResolver storageBackendResolver;
    private final FileResolverFactory fileResolverFactory;
    private final TenantConfigLookup tenantService;

    public SessionStreamController(
            SessionService sessionService,
            MessageService messageService,
            StreamManager streamManager,
            StreamEventEmitter emitter,
            ObjectProvider<FileUrlPort> fileService,
            ObjectProvider<StorageBackendResolver> storageBackendResolver,
            TenantConfigLookup tenantService,
            FileResolverFactory fileResolverFactory) {
        this.sessionService = sessionService;
        this.messageService = messageService;
        this.streamManager = streamManager;
        this.emitter = emitter;
        // StorageBackendResolver 有生产实现（fileserve 桥）；FileUrlPort 的
        // 进程级实现仍属装配项。缺 bean 时按未装配分支降级：引用原样保留成 handle。
        this.fileService = fileService.getIfAvailable();
        this.storageBackendResolver = storageBackendResolver.getIfAvailable();
        this.fileResolverFactory = fileResolverFactory;
        this.tenantService = tenantService;
    }

    // ── 资源引用重写器 ──────────────────────────────────────────────────────

    /**
     * 由请求的 {@code resource_urls} 参数
     * （缺省时取部署默认）构造重写器。
     */
    Rewriter resolveResourceRewriter(String resourceUrls) {
        Mode mode = ResourceUrlMode.resolve(resourceUrls);
        return Rewriter.forRequest(mode,
                fileResolverFactory.create(currentTenant(), fileService, storageBackendResolver));
    }

    private static BizException resourceModeInvalid(String resourceUrls) {
        return BizException.of(SessionCode.RESOURCE_MODE_INVALID, 400,
                resourceUrls == null ? "" : resourceUrls);
    }

    /**
     * 在 {@link #resolveResourceRewriter} 之上再加一层 SSE 用的扣留缓冲。
     *
     * <p>因为一条存储引用可能横跨两个增量，必须**在任何 SSE 头写出之前**调用——
     * 非法取值还能落成普通 JSON 错误。</p>
     */
    StreamRewriter resolveStreamRewriter(String resourceUrls) {
        return new StreamRewriter(resolveResourceRewriter(resourceUrls));
    }

    /**
     * 当前租户的实体，供 {@code FileUrlPortResolver} 读
     * {@code storage_engine_config.default_provider}。
     *
     * <p>{@code TenantContext} 只存 tenantId、不存租户实体，
     * 故此处按 id 取实体（与 {@code SystemController} / {@code HybridSearchPort} 同一写法）。
     * 取不到时返回 null（调用方按无租户降级）。</p>
     */
    private TenantStorageView currentTenant() {
        Long tid = TenantContext.currentTenantId();
        try {
            return tid == null || tid <= 0 ? null : tenantService.storageView(tid);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ── 端点 ───────────────────────────────────────────────────────────────

    @GetMapping("/api/admin/v1/sessions/continue-stream/{sessionId}")
    public SseEmitter continueStream(
            @PathVariable("sessionId") String rawSessionId,
            @RequestParam(value = "messageId", required = false) String rawMessageId,
            @RequestParam(value = Mode.QUERY_PARAM, required = false) String resourceUrls,
            HttpServletRequest request, HttpServletResponse response) throws IOException {

        // 日志消毒：去掉换行/制表/控制字符，防日志注入。
        String sessionId = LogSanitizer.sanitize(rawSessionId);
        if (sessionId.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_INVALID, 400);
        }
        String messageId = LogSanitizer.sanitize(rawMessageId);
        if (messageId.isEmpty()) {
            throw BizException.of(SessionCode.STREAM_MESSAGE_ID_REQUIRED, 400);
        }

        log.info("Continuing stream, session ID: {}, message ID: {}", sessionId, messageId);

        // 必须在写任何 SSE 头之前解析：非法 resource_urls 要能落成普通 400 JSON。
        StreamRewriter resourceRewriter;
        try {
            resourceRewriter = resolveStreamRewriter(resourceUrls);
        } catch (PublicModeForbiddenException e) {
            log.warn("Rejected resource URL mode", e);
            throw BizException.of(SessionCode.RESOURCE_MODE_FORBIDDEN, 403);
        } catch (ResourceModeException e) {
            log.warn("Rejected resource URL mode", e);
            throw resourceModeInvalid(resourceUrls);
        }

        // 会话必须存在且属于本租户
        try {
            sessionService.getSession(sessionId);
        } catch (SessionNotFoundException e) {
            log.debug("Session not found, ID: {}", sessionId);
            throw BizException.of(SessionCode.SESSION_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            log.warn("Failed to serve session stream", e);
            throw BizException.of(SessionCode.INTERNAL_ERROR, 500);
        }

        // 取这条未完成的消息。三种失败各自映射：
        //   会话不可见 → 404 "session not found"
        //   消息不存在 → 404 "record not found"
        //   其它       → 500
        try {
            if (messageService.getMessage(sessionId, messageId) == null) {
                // 防御分支：仓储查不到时抛异常，正常不可达；保留作兜底落点。
                log.debug("Incomplete message not found, session ID: {}, message ID: {}", sessionId, messageId);
                writeJsonError(request, response, 404, SessionCode.INCOMPLETE_MESSAGE_NOT_FOUND);
                return null;
            }
        } catch (SessionNotFoundException e) {
            log.debug("Session not found, ID: {}", sessionId);
            throw BizException.of(SessionCode.SESSION_NOT_FOUND, 404);
        } catch (MessageNotFoundException e) {
            log.debug("Message not found, session ID: {}, message ID: {}", sessionId, messageId);
            throw BizException.of(SessionCode.RECORD_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            log.warn("Failed to serve message stream", e);
            throw BizException.of(SessionCode.INTERNAL_ERROR, 500);
        }

        String requestId = messageService.getMessage(sessionId, messageId).getRequestId();

        // 从 offset 0 读初始事件
        StreamBatch batch;
        try {
            batch = streamManager.getEvents(sessionId, messageId, 0);
        } catch (RuntimeException e) {
            log.warn("Failed to load stream events", e);
            throw BizException.of(SessionCode.STREAM_LOAD_FAILED, 500);
        }
        List<StreamEvent> events = batch.events();

        if (events.isEmpty()) {
            log.warn("No events found in stream, session ID: {}, message ID: {}", sessionId, messageId);
            writeJsonError(request, response, 404, SessionCode.NO_STREAM_EVENTS);
            return null;
        }

        log.info("Preparing to replay {} events and continue streaming, session ID: {}, message ID: {}",
                events.size(), sessionId, messageId);

        // 到这里才开始写 SSE —— 前面任何一步失败都还能落成普通 JSON 错误（未见帧时可正常错误派发）
        SseEmitter sse = SseEndpoints.newStream();
        EmitterSseSink sink = new EmitterSseSink(sse, response);
        SseEndpoints.setHeaders(response);
        AtomicBoolean clientGone = new AtomicBoolean(false);
        sse.onCompletion(() -> clientGone.set(true));
        sse.onTimeout(() -> clientGone.set(true));
        sse.onError(t -> clientGone.set(true));
        Thread.ofVirtual().name("continue-stream").start(() -> {
            StreamEventEmitter.ClientState client = clientGone::get;
            try {

            // 流是否已经结束（回放里出现 complete）
            boolean streamCompleted = false;
            for (StreamEvent evt : events) {
                if (evt.getType() == ResponseType.COMPLETE) {
                    streamCompleted = true;
                    break;
                }
            }

            try {
                for (StreamEvent evt : events) {
                    emitter.emitStreamEvent(sink, evt, requestId, resourceRewriter, client);
                }
            } catch (IOException e) {
                clientGone.set(true);
                log.debug("Client connection closed during replay");
                return;
            }

            if (streamCompleted) {
                log.info("Stream already completed, session ID: {}, message ID: {}", sessionId, messageId);
                SseContract.sendCompletionEvent(sink, requestId);
                return;
            }

            // 继续轮询新事件
            int currentOffset = batch.nextOffset();
            long deadline = System.currentTimeMillis() + MAX_STREAM_DURATION_MILLIS;
            while (System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(POLL_INTERVAL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (clientGone.get()) {
                    log.debug("Client connection closed");
                    return;
                }

                StreamBatch next;
                try {
                    next = streamManager.getEvents(sessionId, messageId, currentOffset);
                } catch (RuntimeException e) {
                    // 读事件失败：把扣留缓冲里还剩的吐出去，然后收工
                    log.error("Failed to get new events", e);
                    try {
                        emitter.flushHeldStreamContent(sink, requestId, resourceRewriter, client);
                    } catch (IOException ignored) {
                        // 客户端已经走了——没有别人可发
                    }
                    return;
                }

                boolean completedNow = false;
                try {
                    for (StreamEvent evt : next.events()) {
                        if (evt.getType() == ResponseType.COMPLETE) {
                            completedNow = true;
                        }
                        emitter.emitStreamEvent(sink, evt, requestId, resourceRewriter, client);
                        if (TurnLifecycle.isTerminalEvent(evt) && evt.getType() != ResponseType.COMPLETE) {
                            // ERROR+done 是终态元素：错误帧已写出，不再轮询
                            log.info("Stream terminated with error, session ID: {}, message ID: {}",
                                    sessionId, messageId);
                            return;
                        }
                    }
                } catch (IOException e) {
                    clientGone.set(true);
                    log.debug("Client connection closed while streaming");
                    return;
                }

                currentOffset = next.nextOffset();

                if (completedNow) {
                    log.info("Stream completed, session ID: {}, message ID: {}", sessionId, messageId);
                    SseContract.sendCompletionEvent(sink, requestId);
                    return;
                }
            }
            log.warn("Stream polling exceeded max duration, session ID: {}, message ID: {}", sessionId, messageId);
            flushHeldQuietly(emitter, sink, requestId, resourceRewriter, client);
            } finally {
                // 早退（complete/断连/超时）与正常结束统一收束；幂等
                SseEndpoints.completeQuietly(sse);
            }
        });
        return sse;
    }

    /** 扣留缓冲兜底刷出（轮询失败/超时路径）；写失败按"客户端已走"静默。 */
    private void flushHeldQuietly(StreamEventEmitter emitter, EmitterSseSink sink,
            String requestId, StreamRewriter resourceRewriter, StreamEventEmitter.ClientState client) {
        try {
            emitter.flushHeldStreamContent(sink, requestId, resourceRewriter, client);
        } catch (IOException ignored) {
            // 客户端已断开
        }
    }

        // ── 辅助 ───────────────────────────────────────────────────────────────

        /**
         * SSE 起流前的 JSON 错误体：{@code {"error":"…"}}（与全局纯字符串错误形态同族）。
         *
         * <p>只能在 SSE 头写出**之前**调用：一旦开始流就不可能退回 JSON 了。</p>
         */
        static void writeJsonError(HttpServletRequest request, HttpServletResponse response,
                                   int status, SessionCode code) throws IOException {
            response.setStatus(status);
            response.setContentType("application/json; charset=utf-8");
            String body = "{\"error\":\""
                    + escapeJsonString(StaticErrorRenderer.render(code, request)) + "\"}";
            response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            response.getOutputStream().flush();
        }


        private static String escapeJsonString(String s) {
            StringBuilder out = new StringBuilder(s.length() + 8);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 32) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.toString();
        }
    }
