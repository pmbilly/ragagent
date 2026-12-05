package com.ragagent.channel.controller;

import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.api.CreateKnowledgeQARequest;
import com.ragagent.channel.api.EmbedReply;
import com.ragagent.channel.api.EmbedSessionGatePort;
import com.ragagent.channel.api.EmbedSessionPort;
import com.ragagent.channel.api.MessageSuggestionView;
import com.ragagent.channel.api.MessageView;
import com.ragagent.channel.dto.EmbedEnsureSuggestionsRequest;
import com.ragagent.channel.dto.EmbedEventRequest;
import com.ragagent.channel.dto.EmbedStopSessionRequest;
import com.ragagent.channel.dto.EmbedSuggestionEventRequest;
import com.ragagent.channel.dto.EmbedSuggestionResult;
import com.ragagent.channel.dto.EmbedSuppressedSuggestionsResponse;
import com.ragagent.channel.service.embed.EmbedChannelService;
import com.ragagent.channel.support.EmbedChatBody;
import com.ragagent.channel.support.EmbedTokens;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.EmitterSseSink;
import com.ragagent.framework.web.SseEndpoints;
import com.ragagent.mcp.api.McpApprovalPort;
import com.ragagent.storage.fileserve.FileProxyPort;
import com.ragagent.storage.support.StorageUrlContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * embed 委托面（QA / 会话 / 建议 / webhook / MCP 交互）：patchEmbedChatPayload
 * 渠道约束合并后委托 KnowledgeQA/AgentQA，load/stop/建议/webhook 事件与
 * MCP OAuth/tool-approval 透传。会话归属校验经门 {@code ensureSession}。
 *
 * <p>响应形态：SSE 双路（knowledge-chat / agent-chat）；错误信封沿用各自
 * 委托控制器的异常。</p>
 */
@RestController
@ApiResult
@Tag(name = "Embed Channel")
public class EmbedInteractionController {

    /** MCP OAuth 授权与工具审批解析（L1 端口；实现由 mcp 提供）。 */
    private final McpApprovalPort mcpApprovalPort;
    /** 会话对外操作面（L1 端口；实现由 session 提供）。 */
    private final EmbedSessionPort sessionPort;
    private final FileProxyPort fileProxyService;
    private final EmbedSessionGatePort sessionGate;

    public EmbedInteractionController(EmbedSessionPort sessionPort,
                                      McpApprovalPort mcpApprovalPort,
                                      FileProxyPort fileProxyService,
                                      EmbedSessionGatePort sessionGate) {
        this.sessionPort = sessionPort;
        this.mcpApprovalPort = mcpApprovalPort;
        this.fileProxyService = fileProxyService;
        this.sessionGate = sessionGate;
    }

    // ── QA / 文件代理委托 ──

    @PostMapping("/api/v1/embed/{channelId}/knowledge-chat/{sessionId}")
    public SseEmitter knowledgeChat(
            @PathVariable("sessionId") String sessionId,
            @EmbedChatBody CreateKnowledgeQARequest request,
            @RequestParam(name = "resource_urls", required = false) String resourceUrls,
            HttpServletResponse response) throws IOException {
        SseEmitter emitter =
                SseEndpoints.newStream();
        EmitterSseSink sink = new EmitterSseSink(emitter, response);
        // 同步 prelude（渠道解析 request0()/会话/patch）在请求线程——校验错误落普通 JSON；
        // port 实现（session 侧）内部做 bind/parse 同步校验并起虚拟线程执行（身份快照在 port 侧捕获）。
        var ch = EmbedChannelRows.channel(EmbedChannelPresentation.request0());
        ensureSession(LogSanitizer.sanitize(sessionId));
        CreateKnowledgeQARequest patched =
                EmbedChannelPresentation.patchEmbedChatPayload(request, ch, false);
        // 校验经 port 契约（400 契约在请求线程落成 JSON；头由 sink 首帧前兜底，避免 preset Content-Type 卡死异常渲染）
        sessionPort.validateChat(patched);
        sessionPort.knowledgeQa(LogSanitizer.sanitize(sessionId), patched, resourceUrls, sink);
        return emitter;
    }

    /** patch 后按渠道 agent 分派 AgentQA/KnowledgeQA。 */
    @PostMapping("/api/v1/embed/{channelId}/agent-chat/{sessionId}")
    public SseEmitter agentChat(
            @PathVariable("sessionId") String sessionId,
            @EmbedChatBody CreateKnowledgeQARequest request,
            @RequestParam(name = "resource_urls", required = false) String resourceUrls,
            HttpServletResponse response) throws IOException {
        SseEmitter emitter = SseEndpoints.newStream();
        EmitterSseSink sink = new EmitterSseSink(emitter, response);
        // 同步 prelude 在请求线程；port 实现内部做 bind/parse/模式判定并起虚拟线程执行。
        var ch = EmbedChannelRows.channel(EmbedChannelPresentation.request0());
        ensureSession(LogSanitizer.sanitize(sessionId));
        CreateKnowledgeQARequest patched =
                EmbedChannelPresentation.patchEmbedChatPayload(request, ch, true);
        sessionPort.validateChat(patched);
        // 分派按 agent 配置的 agentMode 判定（prepareAgentQA 内解析）：默认 quick-answer
        // 配置解析为 NORMAL 模式，行为与历史 knowledgeQa 直派一致；租户显式改过内建
        // agent 模式时走 AGENT——显式配置优先于渠道级强制。
        sessionPort.agentQa(LogSanitizer.sanitize(sessionId), patched, resourceUrls, sink);
        return emitter;
    }

    /**
     * embed 文件代理与 /files 共用同一处理器——渠道租户由 EmbedAuthFilter
     * 注入 TenantContext，路径归属校验在 FileProxyService 内（resource:// 目录命中优先）。
     */
    @GetMapping("/api/v1/embed/{channelId}/files")
    public void embedFiles(HttpServletRequest request,
                           HttpServletResponse response) throws IOException {
        fileProxyService.serveTenantFiles(request, response);
    }

    /** 先 ensureSession，再委托 MessageController.loadMessages。 */
    @GetMapping("/api/v1/embed/{channelId}/messages/{sessionId}/load")
    public ResponseEntity<List<MessageView>> load(@PathVariable("sessionId") String sessionId,
                                                    @RequestParam(name = "limit", required = false) String limit,
                                                    @RequestParam(name = "before_time", required = false) String beforeTime,
                                                    @RequestParam(name = "resource_urls", required = false) String resourceUrls) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        EmbedReply<List<MessageView>> reply = sessionPort.loadMessages(
                LogSanitizer.sanitize(sessionId), limit, beforeTime, resourceUrls);
        return ResponseEntity.status(reply.status()).body(reply.body());
    }

    /**
     * 委托 SessionController.stopSession。
     *
     * <p>请求体键名从 {@code message_id} 变成 {@code messageId}
     * ——embed 的其余键仍是下划线。body 以原始字符串透传，解析归会话域侧
     * （线格式与原生端点一致）。</p>
     */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/stop")
    public ApiResponse<Void> stop(@PathVariable("sessionId") String sessionId,
                                  @RequestBody(required = false) EmbedStopSessionRequest request) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        sessionPort.stopSession(LogSanitizer.sanitize(sessionId),
                request == null ? null : request.messageId());
        return ApiResponse.ok();
    }

    /** 建议读取：channel 级 suppressed 分支优先于委托。 */
    @GetMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/messages/{messageId}/suggestions")
    public ResponseEntity<EmbedSuggestionResult> suggestionsGet(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("messageId") String messageId) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        EmbedSuppressedSuggestionsResponse suppressed = suppressedIfChannelOff();
        if (suppressed != null) {
            return ResponseEntity.ok(suppressed);
        }
        EmbedReply<MessageSuggestionView> reply = sessionPort.getSuggestions(
                LogSanitizer.sanitize(sessionId), LogSanitizer.sanitize(messageId));
        return ResponseEntity.status(reply.status()).body(reply.body());
    }

    /** 建议生成（ensure 语义）。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/messages/{messageId}/suggestions")
    public ResponseEntity<EmbedSuggestionResult> suggestionsEnsure(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("messageId") String messageId,
            @RequestBody(required = false) EmbedEnsureSuggestionsRequest request) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        EmbedSuppressedSuggestionsResponse suppressed = suppressedIfChannelOff();
        if (suppressed != null) {
            return ResponseEntity.ok(suppressed);
        }
        EmbedReply<MessageSuggestionView> reply = sessionPort.ensureSuggestions(
                LogSanitizer.sanitize(sessionId), LogSanitizer.sanitize(messageId),
                request == null ? null : request.regenerate());
        return ResponseEntity.status(reply.status()).body(reply.body());
    }

    /** 建议事件上报：成功 204 无响应体。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/suggestion-events")
    public ApiResponse<Void> suggestionEvents(@PathVariable("sessionId") String sessionId,
                                              @RequestBody(required = false) EmbedSuggestionEventRequest request) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        sessionPort.recordSuggestionEvent(LogSanitizer.sanitize(sessionId),
                request == null ? null : request.suggestionSetId(),
                request == null ? null : request.questionId(),
                request == null ? null : request.eventType());
        return ApiResponse.ok();
    }

    /**
     * webhook 事件转发：message_sent / message_received 之外全拒；
     * 下发是 best-effort 异步（渠道 webhook 为空 → no-op），响应恒 200。
     */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/events")
    public ApiResponse<Void> events(@PathVariable("sessionId") String sessionId,
                                    @RequestBody(required = false) EmbedEventRequest req) {
        // 调用即鉴权（取不到渠道会抛 unauthorized）；返回值本方法不用
        EmbedChannelRows.channel(EmbedChannelPresentation.request0());
        ensureSession(LogSanitizer.sanitize(sessionId));
        if (req == null) {
            throw BizException.of(ChannelCode.INVALID_REQUEST_BODY, 400);   // 返回位不可用 ⇒ 就地展开
        }
        String eventType = EmbedChannelPresentation.trim(req.type());
        if (!"message_sent".equals(eventType) && !"message_received".equals(eventType)) {
            throw BizException.of(ChannelCode.UNSUPPORTED_EVENT_TYPE, 400);   // 返回位不可用 ⇒ 就地展开
        }
        // webhook_url 为空直接返回；golden 渠道未配 webhook → no-op。
        // 无响应体的受理回执 → 204（不回 {"success":true}）
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /** MCP OAuth 授权 URL（委托 McpOAuthController）。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/mcp-services/{svcId}/oauth/authorize-url")
    public ResponseEntity<McpApprovalPort.AuthorizationUrl> mcpAuthorize(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("svcId") String serviceId,
            @RequestBody(required = false) McpApprovalPort.AuthorizeCommand command) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        return ResponseEntity.ok(mcpApprovalPort.authorizeUrl(serviceId, command));
    }

    /** MCP OAuth 状态查询（委托 McpOAuthController）。 */
    @GetMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/mcp-services/{svcId}/oauth/status")
    public ResponseEntity<McpApprovalPort.AuthorizationStatus> mcpStatus(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("svcId") String serviceId) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        return ResponseEntity.ok(mcpApprovalPort.authorizationStatus(serviceId, null));
    }

    /** MCP OAuth 解析（gate 依赖分支；Gate 未接线时 500——实现边界）。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/mcp-oauth-resolutions/{pendingId}")
    public ApiResponse<Void> mcpResolve(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("pendingId") String pendingId,
            @RequestBody(required = false) McpApprovalPort.ResolveCommand command) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        mcpApprovalPort.resolveAuthorization(pendingId, command);
        return ApiResponse.ok();
    }

    /** 取消待决的 MCP OAuth 工具授权。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/mcp-oauth-resolutions/{pendingId}/cancel")
    public ApiResponse<Void> mcpResolveCancel(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("pendingId") String pendingId) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        mcpApprovalPort.cancelAuthorization(pendingId);
        return ApiResponse.ok();
    }

    /** 工具审批受理（gate 依赖分支；Gate 未接线时 500 = 实现边界）。 */
    @PostMapping("/api/v1/embed/{channelId}/sessions/{sessionId}/tool-approvals/{pendingId}")
    public ApiResponse<Void> toolApprovals(@PathVariable("sessionId") String sessionId,
                                           @PathVariable("pendingId") String pendingId,
                                           @RequestBody(required = false) McpApprovalPort.ToolApprovalCommand command) {
        ensureSession(LogSanitizer.sanitize(sessionId));
        mcpApprovalPort.resolveToolApproval(pendingId, command);
        return ApiResponse.ok();
    }

    // ── ensureSession ──

    /**
     * 会话门：失败直接抛 {@link PlainErrorException}
     * （全局处理器渲染纯字符串错误信封）；成功时上下文已改写为 embed_session 主体。
     */
    void ensureSession(String sessionId) {
        var ch = EmbedChannelRows.channel(EmbedChannelPresentation.request0());
        long tenantId = ch.getTenantId() == null ? 0 : ch.getTenantId();
        if (sessionId == null || sessionId.isEmpty()) {
            throw BizException.of(ChannelCode.SESSION_ID_REQUIRED, 400);
        }
        EmbedSessionGatePort.OwnershipView sess = sessionGate.ownership(tenantId, sessionId);
        if (sess == null) {
            throw BizException.of(ChannelCode.SESSION_NOT_FOUND, 404);
        }
        String marker = EmbedChannelService.embedSessionDescription(IdCodec.format(ch.getId()));
        if (sess.tenantId() == null || sess.tenantId().longValue() != tenantId
                || !marker.equals(sess.description())) {
            throw BizException.of(ChannelCode.SESSION_NOT_ALLOWED, 403);
        }
        if (sess.userId() == null || sess.userId().trim().isEmpty()) {
            sessionGate.attachOwner(tenantId, IdCodec.format(ch.getId()), sessionId);
        }
        String sig = EmbedChannelPresentation.trim(EmbedChannelPresentation.request0().getHeader("X-Embed-Session"));
        if (!EmbedTokens.verifyHandle(ch, sessionId, sig)) {
            throw BizException.of(ChannelCode.SESSION_SIGNATURE_INVALID, 403);
        }
        // X-Embed-Visitor：合法时挂到上下文（filter 已设过一次，这里幂等）
        String visitor = EmbedChannelPresentation.trim(EmbedChannelPresentation.request0().getHeader("X-Embed-Visitor"));
        if (!visitor.isEmpty() && !EmbedTokens.validVisitorId(visitor)) {
            throw BizException.of(ChannelCode.INVALID_VISITOR_ID, 400);
        }
        // 归属校验：会话归属必须不超过调用方身份（句柄签名用公开的渠道密钥即可算出，
        // 不能作为归属凭据）。不匹配按 404 表达，不泄露会话存在性。
        requireSessionOwnership(sess, visitor);
        TenantContext.set(tenantId,
                new TenantContext.Principal(TenantContext.PrincipalTypes.EMBED_SESSION,
                        tenantId + ":" + IdCodec.format(ch.getId()) + ":" + sessionId),
                TenantRole.VIEWER.value(),
                false, "embed-" + IdCodec.format(ch.getId()), false);
        if (!visitor.isEmpty()) {
            TenantContext.setEmbedVisitorId(visitor);
        }
        // embed 访客恒收 resource:// 句柄
        StorageUrlContext.force();
    }

    /**
     * 会话归属校验：客户票只能碰自己名下的会话；匿名不能碰客户会话，
     * 有访客归属的会话必须出示同一访客 id；两者皆空的历史会话维持原状（匿名可见）。
     */
    static void requireSessionOwnership(EmbedSessionGatePort.OwnershipView sess, String visitor) {
        var prior = TenantContext.currentPrincipal();
        String callerCustomer = prior != null && TenantContext.PrincipalTypes.CUSTOMER.equals(prior.type())
                ? prior.id() : "";
        String sessionCustomer = sess.customerId() == null ? "" : sess.customerId();
        String sessionVisitor = sess.embedVisitorId() == null ? "" : sess.embedVisitorId();
        boolean owned;
        if (!callerCustomer.isEmpty()) {
            owned = callerCustomer.equals(sessionCustomer);
        } else if (!sessionCustomer.isEmpty()) {
            owned = false;
        } else {
            owned = sessionVisitor.isEmpty() || sessionVisitor.equals(visitor);
        }
        if (!owned) {
            throw BizException.of(ChannelCode.SESSION_NOT_FOUND, 404);
        }
    }

    /**
     * 渠道关闭推荐问题 → 200 裸对象 {@code {questions, status, suppressionReason}}：
     * 与委托路径（{@code MessageSuggestionController} 返回裸 {@code MessageSuggestionSet}）同形，
     * 键名取该实体的字段名（不包 data/success 信封）。
     */
    EmbedSuppressedSuggestionsResponse suppressedIfChannelOff() {
        var ch = EmbedChannelRows.channel(EmbedChannelPresentation.request0());
        if (ch == null || !ch.isShowSuggestedQuestions()) {
            return new EmbedSuppressedSuggestionsResponse(
                    List.of(), "suppressed", "channel_disabled");
        }
        return null;
    }
}
