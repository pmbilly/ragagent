package com.ragagent.channel.controller;

import com.ragagent.channel.api.EmbedSessionOps;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.domain.EmbedTokenStore;
import com.ragagent.channel.service.EmbedChannelService;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.channel.support.EmbedTokens;
import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * embed 公开面协作者（自 {@link EmbedChannelController} 拆出的公开段）：
 * session token 兑换、公开配置、
 * 推荐问题、chunk 读取与访客会话创建。EmbedAuthFilter 已在过滤器层跑完。
 * 持门面回引（ctrl）取 service/sessionService/sessionRepository；渠道解析与
 * 响应组构件经门面类名调用。
 */
final class EmbedChannelPublicOps {

    /** 历史会话列表上限。 */
    private static final int MAX_HISTORY_SESSIONS = 50;

    private final EmbedChannelService service;
    private final EmbedSessionOps embedSessionOps;
    private final CustomerAccountPort customerAccountPort;

    EmbedChannelPublicOps(EmbedChannelService service, EmbedSessionOps embedSessionOps,
                          CustomerAccountPort customerAccountPort) {
        this.service = service;
        this.embedSessionOps = embedSessionOps;
        this.customerAccountPort = customerAccountPort;
    }

    // ── 公开面（EmbedAuthFilter 已跑） ──

    /** 只有 publish token 能换 session token。 */
    /** 换取访客会话令牌：{expiresIn, sessionToken}。 */
    public record ExchangeResponse(int expiresIn, String sessionToken) {
    }

    public ResponseEntity<ExchangeResponse> exchange(@PathVariable("channelId") String channelId,
                                                     @RequestBody(required = false) String rawBody) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        String auth = EmbedChannelController.trim(EmbedChannelController.request0().getHeader("Authorization"));
        boolean publishToken = auth.startsWith("Embed ")
                && !EmbedTokens.isSessionToken(auth.substring("Embed ".length()));
        if (!publishToken) {
            return EmbedChannelController.plainError(403, "publish token required");
        }
        String customerId = resolveCustomerId(ch, rawBody);
        EmbedChannelService.IssueResult result;
        try {
            result = service.issueSessionToken(ch.getId(), customerId);
        } catch (EmbedError e) {
            if (e.kind == EmbedError.Kind.SESSION_UNAVAILABLE) {
                return EmbedChannelController.plainError(503, "session tokens unavailable");
            }
            return EmbedChannelController.plainError(500, "failed to issue session token");
        }
        return ResponseEntity.ok(new ExchangeResponse(result.expiresIn(), result.token()));
    }

    /** 匿名会话升级为客户：需要现有会话令牌 + 宿主签名的 customerToken。 */
    public record IdentifyResponse(String sessionToken, int expiresIn, String customerId) {
    }

    public ResponseEntity<IdentifyResponse> identify(@PathVariable("channelId") String channelId,
                                                     @RequestBody(required = false) String rawBody) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        String token = EmbedChannelController.trim(EmbedChannelController.request0().getHeader("Authorization"));
        String current = token.startsWith("Embed ") ? token.substring("Embed ".length()).trim() : "";
        EmbedTokenStore.SessionBinding binding;
        try {
            binding = service.resolveSessionBinding(current);
        } catch (EmbedError e) {
            return EmbedChannelController.plainError(503, "session tokens unavailable");
        }
        if (binding == null || !binding.channelId().equals(ch.getId())) {
            return EmbedChannelController.plainError(401, "invalid embed channel or token");
        }
        String customerToken = readCustomerToken(rawBody);
        if (customerToken.isEmpty()) {
            return EmbedChannelController.plainError(400, "customer token is required");
        }
        var verification = CustomerIdentityToken.verify(service.ssoSecretView(ch), customerToken);
        if (verification.payload() == null) {
            return EmbedChannelController.plainError(401, "invalid customer token");
        }
        String customerId = customerAccountPort.ensure(ch.getTenantId(), verification.payload().subject(),
                verification.payload().displayName(), verification.payload().avatar());
        EmbedChannelService.IssueResult result;
        try {
            result = service.issueSessionToken(ch.getId(), customerId);
        } catch (EmbedError e) {
            return EmbedChannelController.plainError(503, "session tokens unavailable");
        }
        return ResponseEntity.ok(new IdentifyResponse(result.token(), result.expiresIn(), customerId));
    }

    /** 宿主签名的客户令牌：仅在验签通过时换成 customerId；否则匿名。 */
    private String resolveCustomerId(EmbedChannelEntity ch, String rawBody) {
        String customerToken = readCustomerToken(rawBody);
        if (customerToken.isEmpty()) {
            return "";
        }
        var verification = CustomerIdentityToken.verify(service.ssoSecretView(ch), customerToken);
        return verification.payload() == null ? "" : customerAccountPort.ensure(ch.getTenantId(),
                verification.payload().subject(), verification.payload().displayName(),
                verification.payload().avatar());
    }

    private static String readCustomerToken(String rawBody) {
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.isEmpty()) {
            return "";
        }
        try {
            return JsonMappers.lenient().readTree(body).path("customerToken").asText("").trim();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** 公开配置视图。 */
    public ResponseEntity<com.fasterxml.jackson.databind.node.ObjectNode> config(@PathVariable("channelId") String channelId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        return ResponseEntity.ok(service.publicConfig(ch));
    }

    /** 公开建议问题（开关关闭或失败时返回空列表）。 */
    /** 推荐问题：{questions:[...]}。 */
    public record SuggestedQuestionsResponse(List<Object> questions) {
    }

    public ResponseEntity<SuggestedQuestionsResponse> suggestedQuestions(
            @PathVariable("channelId") String channelId,
            @RequestParam(name = "limit", required = false) String limit) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        if (!ch.isShowSuggestedQuestions()) {
            return ResponseEntity.ok(new SuggestedQuestionsResponse(List.of()));
        }
        int limitInt = 0;
        if (limit != null && !limit.isEmpty()) {
            try {
                int n = Integer.parseInt(limit);
                if (n > 0) {
                    limitInt = Math.min(n, 12);
                }
            } catch (NumberFormatException ignored) {
                // 解析失败按"未指定"处理
            }
        }
        java.util.List<Object> questions;
        try {
            questions = service.suggestedQuestions(ch, limitInt);
        } catch (RuntimeException e) {
            return EmbedChannelController.plainError(500, "failed to load suggested questions");
        }
        return ResponseEntity.ok(new SuggestedQuestionsResponse(questions == null ? List.of() : questions));
    }

    /** 公开分块读取（白名单校验 + 404/403 分支）。 */
    public ResponseEntity<?> chunk(@PathVariable("chunkId") String chunkId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        String cid = LogSanitizer.sanitize(chunkId);
        if (cid.isEmpty()) {
            return EmbedChannelController.plainError(400, "chunk_id is required");
        }
        try {
            ChunkRowView chunk = service.embedChunk(ch, cid);
            return ResponseEntity.ok(chunk);
        } catch (EmbedChannelService.ChunkNotFoundError e) {
            return EmbedChannelController.plainError(404, "chunk not found");
        } catch (EmbedChannelService.ChunkForbiddenError e) {
            return EmbedChannelController.plainError(403, "chunk not accessible");
        }
    }

    /** 创建访客会话：201 {id, sig}。访客 id（可选）随会话落库，供历史会话列表。 */
    /** 新建访客会话：{id, sig}。 */

    /** 当前请求是不是登录客户；是则返回 customerId，否则空串。 */
    private static String currentCustomerId() {
        var principal = TenantContext.currentPrincipal();
        return principal != null && TenantContext.PrincipalTypes.CUSTOMER.equals(principal.type())
                ? principal.id() : "";
    }

    public record SessionCreatedResponse(String id, String sig) {
    }

    public ResponseEntity<SessionCreatedResponse> createSession(
            @PathVariable("channelId") String channelId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        long tenantId = EmbedChannelController.currentTenant();
        String visitor = EmbedChannelController.trim(
                EmbedChannelController.request0().getHeader("X-Embed-Visitor"));
        if (!visitor.isEmpty() && !EmbedChannelController.validVisitor(visitor)) {
            return EmbedChannelController.plainError(400, "invalid embed visitor id");
        }
        String customerId = currentCustomerId();
        String createdId;
        try {
            createdId = customerId.isEmpty()
                    ? embedSessionOps.createVisitorSession(tenantId, ch.getId(),
                            EmbedChannelService.embedSessionDescription(ch.getId()), visitor)
                    : embedSessionOps.createCustomerSession(tenantId, ch.getId(),
                            EmbedChannelService.embedSessionDescription(ch.getId()), customerId);
        } catch (RuntimeException e) {
            return EmbedChannelController.plainError(500, "failed to create session");
        }
        return ResponseEntity.status(201)
                .body(new SessionCreatedResponse(createdId, EmbedTokens.signHandle(ch, createdId)));
    }

    /**
     * 删除本访客在本渠道下的一个历史会话（软删）。
     *
     * <p>只允许删本渠道 marker + 本访客名下的会话；不属于该访客时返回 404，
     * 不泄露会话是否存在。删除后该会话不再出现在历史列表里。</p>
     */
    /** 删除访客会话：{deleted:true}。 */
    public record SessionDeletedResponse(boolean deleted) {
    }

    public ResponseEntity<SessionDeletedResponse> deleteSession(
            @PathVariable("channelId") String channelId,
            @PathVariable("sessionId") String sessionId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        long tenantId = EmbedChannelController.currentTenant();
        String visitor = EmbedChannelController.trim(
                EmbedChannelController.request0().getHeader("X-Embed-Visitor"));
        String customerId = currentCustomerId();
        if (customerId.isEmpty() && !EmbedChannelController.validVisitor(visitor)) {
            return EmbedChannelController.plainError(400, "invalid embed visitor id");
        }
        boolean deleted;
        try {
            deleted = customerId.isEmpty()
                    ? embedSessionOps.deleteVisitorSession(tenantId,
                            EmbedChannelService.embedSessionDescription(ch.getId()), visitor, sessionId)
                    : embedSessionOps.deleteCustomerSession(tenantId,
                            EmbedChannelService.embedSessionDescription(ch.getId()), customerId, sessionId);
        } catch (RuntimeException e) {
            return EmbedChannelController.plainError(500, "failed to delete session");
        }
        if (!deleted) {
            return EmbedChannelController.plainError(404, "session not found");
        }
        return ResponseEntity.ok(new SessionDeletedResponse(true));
    }

    /**
     * 访客历史会话列表：{@code {sessions:[{id, title, updatedAt, sig}]}}。
     *
     * <p>只含本渠道 + 本访客、**说过话**的会话（空会话不进列表）；按最后活动倒序，
     * 上限 {@value #MAX_HISTORY_SESSIONS} 条。逐条附会话句柄签名——读消息时必须出示，
     * 而前端只在创建会话时领过一次。</p>
     */
    /** 访客历史会话条目。 */
    public record SessionItem(String id, String title, OffsetDateTime updatedAt, String sig) {
    }

    /** 访客历史会话列表：{sessions:[...]}。 */
    public record SessionsResponse(List<SessionItem> sessions) {
    }

    // ── 当前身份 / 登录改归（upgradeable/required 的登录链路） ──

    /** 当前身份视图：customerId 为空表示匿名访客。 */
    public record ViewerResponse(String customerId, String displayName, String avatar) {
    }

    /** 当前访问者身份：挂件据此判断显示登录入口还是聊天（匿名恒 200 空串，不报错）。 */
    public ResponseEntity<ViewerResponse> viewer(@PathVariable("channelId") String channelId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        String customerId = currentCustomerId();
        if (customerId.isEmpty()) {
            return ResponseEntity.ok(new ViewerResponse("", "", ""));
        }
        CustomerAccountPort.CustomerProfile profile =
                customerAccountPort.findProfile(ch.getTenantId(), customerId);
        return ResponseEntity.ok(new ViewerResponse(customerId,
                profile == null ? "" : profile.displayName(),
                profile == null ? "" : profile.avatar()));
    }

    /** 改归结果：{claimed}。 */
    public record ClaimResponse(int claimed) {
    }

    /**
     * 登录改归（凭据 = 客户会话票 + X-Embed-Visitor）：把该访客在本渠道的历史会话
     * 全部改到客户名下；改归后旧匿名票立即失去访问（会话归属校验）。幂等。
     */
    public ResponseEntity<ClaimResponse> claim(@PathVariable("channelId") String channelId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        String customerId = currentCustomerId();
        if (customerId.isEmpty()) {
            return EmbedChannelController.plainError(401, "customer token required");
        }
        String visitor = EmbedChannelController.trim(
                EmbedChannelController.request0().getHeader("X-Embed-Visitor"));
        if (!EmbedTokens.validVisitorId(visitor)) {
            return EmbedChannelController.plainError(400, "invalid embed visitor id");
        }
        long tenantId = EmbedChannelController.currentTenant();
        int claimed;
        try {
            claimed = embedSessionOps.claimVisitorSessions(tenantId,
                    EmbedChannelService.embedSessionDescription(ch.getId()), customerId, visitor);
        } catch (RuntimeException e) {
            return EmbedChannelController.plainError(500, "failed to claim sessions");
        }
        return ResponseEntity.ok(new ClaimResponse(claimed));
    }

    public ResponseEntity<SessionsResponse> listSessions(
            @PathVariable("channelId") String channelId) {
        EmbedChannelEntity ch = EmbedChannelRows.channel(EmbedChannelController.request0());
        long tenantId = EmbedChannelController.currentTenant();
        String visitor = EmbedChannelController.trim(
                EmbedChannelController.request0().getHeader("X-Embed-Visitor"));
        String customerId = currentCustomerId();
        if (customerId.isEmpty() && !EmbedChannelController.validVisitor(visitor)) {
            return EmbedChannelController.plainError(400, "invalid embed visitor id");
        }
        List<EmbedSessionOps.VisitorSessionRow> rows;
        try {
            rows = customerId.isEmpty()
                    ? embedSessionOps.visitorSessions(tenantId,
                            EmbedChannelService.embedSessionDescription(ch.getId()), visitor,
                            MAX_HISTORY_SESSIONS)
                    : embedSessionOps.customerSessions(tenantId,
                            EmbedChannelService.embedSessionDescription(ch.getId()), customerId,
                            MAX_HISTORY_SESSIONS);
        } catch (RuntimeException e) {
            return EmbedChannelController.plainError(500, "failed to load sessions");
        }
        List<SessionItem> sessions = new ArrayList<>(rows.size());
        for (EmbedSessionOps.VisitorSessionRow row : rows) {
            sessions.add(new SessionItem(row.id(), row.title() == null ? "" : row.title(),
                    row.updatedAt(), EmbedTokens.signHandle(ch, row.id())));
        }
        return ResponseEntity.ok(new SessionsResponse(sessions));
    }
}
