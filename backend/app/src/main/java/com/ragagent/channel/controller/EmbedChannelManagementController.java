package com.ragagent.channel.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.api.EmbedSessionGatePort;
import com.ragagent.channel.dto.EmbedChannelRequest;
import com.ragagent.channel.dto.SsoSecretRotateRequest;
import com.ragagent.channel.service.embed.EmbedChannelService;
import com.ragagent.channel.service.embed.EmbedChannelUpdateCommand;
import com.ragagent.channel.service.embed.EmbedSsoSecretService;
import com.ragagent.channel.support.EmbedChannelValidations;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.channel.support.EmbedFramePolicy;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * embed 渠道管理面（JWT + RBAC + API-Key manage_channels 门）：POST/GET
 * /agents/:id/embed-channels、GET/PUT/DELETE /embed-channels/:channelId、
 * rotate-token、rotate/reveal/revoke-sso-secret、preview-session、stats 与
 * embed-frame-policy。错误经 {@code writeMgmtError} 统一形态。
 *
 * <h2>响应形态</h2>
 * <ul>
 * <li>管理面响应键<b>字母序</b>（TreeMap 构建）；create 是 201；</li>
 * <li>错误是纯字符串 {@code {"error":"…"}}。</li>
 * </ul>
 */
@RestController
@ApiResult
@Tag(name = "Embed Channel")
public class EmbedChannelManagementController {

    private final EmbedChannelService service;
    private final EmbedSsoSecretService ssoSecretService;
    private final EmbedSessionGatePort sessionGate;

    public EmbedChannelManagementController(EmbedChannelService service, EmbedSessionGatePort sessionGate,
                                            EmbedSsoSecretService ssoSecretService) {
        this.service = service;
        this.sessionGate = sessionGate;
        this.ssoSecretService = ssoSecretService;
    }

    @PostMapping({"/api/admin/v1/agents/{id}/embed-channels", "/api/open/v1/agents/{id}/embed-channels"})
    public ResponseEntity<EmbedChannelRows.EmbedChannelRow> create(@PathVariable("id") String agentId,
                                                      @RequestBody(required = false) EmbedChannelRequest req) {
        requireChannelBody(req);
        try {
            service.validateAllowedOrigins(EmbedChannelPresentation.stringList(req.allowedOrigins()));
            if (req.launcherIcon() != null) {
                EmbedChannelValidations.validateLauncherIcon(req.launcherIcon().trim());
            }
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
        var input = EmbedChannelPresentation.newChannelInput();
        input.setName(EmbedChannelPresentation.orEmpty(req.name()));
        input.setEnabled(Boolean.TRUE.equals(req.enabled()));
        input.setAllowedOrigins(EmbedChannelPresentation.allowedOriginsColumn(req.allowedOrigins()));
        input.setWelcomeMessage(EmbedChannelPresentation.orEmpty(req.welcomeMessage()));
        input.setRateLimitPerMinute(req.rateLimitPerMinute() == null ? 0 : req.rateLimitPerMinute());
        input.setRateLimitPerDay(req.rateLimitPerDay() == null ? 0 : req.rateLimitPerDay());
        input.setVisitorRateLimitPerMinute(req.visitorRateLimitPerMinute() == null
                ? 20 : req.visitorRateLimitPerMinute());
        input.setVisitorRateLimitPerDay(req.visitorRateLimitPerDay() == null
                ? 1000 : req.visitorRateLimitPerDay());
        input.setPrimaryColor(EmbedChannelPresentation.orEmpty(req.primaryColor()));
        input.setPageTitle(EmbedChannelPresentation.orEmpty(req.pageTitle()));
        input.setHeaderTitleMode(EmbedChannelPresentation.orEmpty(req.headerTitleMode()));
        input.setAuthMode(req.authMode());
        input.setShowSuggestedQuestions(!Boolean.FALSE.equals(req.showSuggestedQuestions()));
        input.setShowThinking(Boolean.TRUE.equals(req.showThinking()));
        input.setWidgetPosition(EmbedChannelPresentation.orEmpty(req.widgetPosition()));
        input.setAllowWebSearch(Boolean.TRUE.equals(req.allowWebSearch()));
        input.setAllowFileUpload(Boolean.TRUE.equals(req.allowFileUpload()));
        input.setDefaultLocale(EmbedChannelService.normalizeDefaultLocale(EmbedChannelPresentation.orEmpty(req.defaultLocale())));
        input.setLauncherIcon(EmbedChannelPresentation.orEmpty(req.launcherIcon()));
        try {
            var ch = service.create(EmbedChannelPresentation.currentTenant(), LogSanitizer.sanitize(agentId), input);
            // 201 + 裸对象
            return ResponseEntity.status(201).body(EmbedChannelRows.row(ch, true));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 渠道列表（按 agent；列表行不含 publish token）。 */
    @GetMapping({"/api/admin/v1/agents/{id}/embed-channels", "/api/open/v1/agents/{id}/embed-channels"})
    public ResponseEntity<List<EmbedChannelRows.EmbedChannelRow>> listByAgent(@PathVariable("id") String agentId) {
        try {
            var rows =
                    service.listByAgent(EmbedChannelPresentation.currentTenant(), LogSanitizer.sanitize(agentId));
            return ResponseEntity.ok(EmbedChannelRows.rows(rows));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 全租户渠道列表（跨 agent，publish token 永不出现在列表里）。 */
    @GetMapping({"/api/admin/v1/embed-channels", "/api/open/v1/embed-channels"})
    public ResponseEntity<List<EmbedChannelRows.EmbedChannelRow>> listAll() {
        try {
            return ResponseEntity.ok(EmbedChannelRows.rows(service.listByTenant(EmbedChannelPresentation.currentTenant())));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 管理详情（**含** publish token）。 */
    @GetMapping({"/api/admin/v1/embed-channels/{channelId}", "/api/open/v1/embed-channels/{channelId}"})
    public ResponseEntity<EmbedChannelRows.EmbedChannelRow> get(@PathVariable("channelId") String channelId) {
        try {
            var ch = service.getOwnedChannel(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
            return ResponseEntity.ok(EmbedChannelRows.row(ch, true));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 更新渠道：200 + 行视图（不含 publish token）。 */
    @PutMapping({"/api/admin/v1/embed-channels/{channelId}", "/api/open/v1/embed-channels/{channelId}"})
    public ResponseEntity<EmbedChannelRows.EmbedChannelRow> update(@PathVariable("channelId") String channelId,
                                                      @RequestBody(required = false) EmbedChannelRequest req) {
        requireChannelBody(req);
        try {
            if (req.allowedOrigins() != null) {
                service.validateAllowedOrigins(EmbedChannelPresentation.stringList(req.allowedOrigins()));
            }
            if (req.webhookUrl() != null) {
                EmbedChannelValidations.validateWebhookUrl(req.webhookUrl());
            }
            if (req.launcherIcon() != null) {
                EmbedChannelValidations.validateLauncherIcon(req.launcherIcon().trim());
            }
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
        EmbedChannelUpdateCommand cmd = new EmbedChannelUpdateCommand();
        cmd.name = EmbedChannelPresentation.orEmpty(req.name());
        cmd.welcomeMessage = req.welcomeMessage();
        cmd.primaryColor = req.primaryColor();
        cmd.pageTitle = req.pageTitle();
        cmd.headerTitleMode = req.headerTitleMode();
        cmd.authMode = req.authMode();
        cmd.widgetPosition = req.widgetPosition();
        cmd.agentId = req.agentId();
        cmd.enabled = req.enabled();
        cmd.showSuggested = req.showSuggestedQuestions();
        cmd.showThinking = req.showThinking();
        cmd.allowWebSearch = req.allowWebSearch();
        cmd.allowFileUpload = req.allowFileUpload();
        cmd.defaultLocale = req.defaultLocale();
        cmd.webhookUrl = req.webhookUrl();
        cmd.webhookSecret = req.webhookSecret();
        cmd.launcherIcon = req.launcherIcon();
        cmd.rateLimitPerMinute = req.rateLimitPerMinute() == null ? 0 : req.rateLimitPerMinute();
        cmd.rateLimitPerDay = req.rateLimitPerDay() == null ? 0 : req.rateLimitPerDay();
        cmd.visitorRateLimitPerMinute = req.visitorRateLimitPerMinute() == null
                ? 0 : req.visitorRateLimitPerMinute();
        cmd.visitorRateLimitPerDay = req.visitorRateLimitPerDay() == null
                ? 0 : req.visitorRateLimitPerDay();
        // ⚠️ golden 钉死：allowed_origins 缺键 → 列值整列覆写为 JSON "null"（allowlist 清空）
        cmd.allowedOriginsColumn = req.allowedOrigins() == null
                ? "null" : req.allowedOrigins().toString();
        try {
            var ch = service.update(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId), cmd);
            return ResponseEntity.ok(EmbedChannelRows.row(ch, false));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 删除渠道 → **204**（同步完成的删除无响应体，不回 {"success":true}）。 */
    @DeleteMapping({"/api/admin/v1/embed-channels/{channelId}", "/api/open/v1/embed-channels/{channelId}"})
    public ApiResponse<Void> delete(@PathVariable("channelId") String channelId) {
        try {
            service.delete(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /** 轮换发布令牌：200 + 含新 token 的行。 */
    @PostMapping({"/api/admin/v1/embed-channels/{channelId}/rotate-token", "/api/open/v1/embed-channels/{channelId}/rotate-token"})
    public ResponseEntity<EmbedChannelRows.EmbedChannelRow> rotate(@PathVariable("channelId") String channelId) {
        try {
            var result = service.rotateToken(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
            return ResponseEntity.ok(EmbedChannelRows.row(result.channel(), result.token()));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 轮换 SSO 密钥的响应：明文只在此出现一次；droppedPrevious 表示更早的旧密钥被丢弃。 */
    public record SsoSecretResponse(String ssoSecret, boolean droppedPrevious) {
    }

    /**
     * 轮换 SSO 密钥：200 + 一次性明文（列表/详情/回显之外的响应永不含密钥）。
     * 请求体可选 {@code {"graceSeconds":0}}：0 = 不保留旧密钥（立即切断），缺省 24 小时过渡。
     */
    @PostMapping({"/api/admin/v1/embed-channels/{channelId}/rotate-sso-secret", "/api/open/v1/embed-channels/{channelId}/rotate-sso-secret"})
    public ResponseEntity<SsoSecretResponse> rotateSsoSecret(@PathVariable("channelId") String channelId,
                                                                                 @RequestBody(required = false) SsoSecretRotateRequest request) {
        try {
            var result = ssoSecretService.rotate(EmbedChannelPresentation.currentTenant(),
                    EmbedChannelPresentation.trim(channelId), parseGraceSeconds(request));
            return ResponseEntity.ok(new SsoSecretResponse(result.ssoSecret(), result.droppedPrevious()));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 请求体的 graceSeconds：缺键/空体 = 缺省 24 小时；非整数或越界由 ops 校验落 400。 */
    private static long parseGraceSeconds(SsoSecretRotateRequest request) {
        if (request == null || request.graceSeconds() == null || request.graceSeconds().isNull()) {
            return EmbedSsoSecretService.PREV_GRACE_SECONDS;
        }
        JsonNode value = request.graceSeconds();
        if (!value.canConvertToLong()) {
            throw EmbedError.validation(ChannelCode.GRACE_SECONDS_INTEGER);
        }
        return value.asLong();
    }

    /** 渠道 create/update 的空体语义：1001001012，400。 */
    private static void requireChannelBody(EmbedChannelRequest request) {
        if (request == null) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
    }

    /** 回显结果：{ssoSecret}。 */
    public record RevealResponse(String ssoSecret) {
    }

    /** 回显 SSO 密钥明文（仅 ADMIN；未配置 404；每次回显写审计）。 */
    @PostMapping({"/api/admin/v1/embed-channels/{channelId}/reveal-sso-secret", "/api/open/v1/embed-channels/{channelId}/reveal-sso-secret"})
    public ResponseEntity<RevealResponse> revealSsoSecret(
            @PathVariable("channelId") String channelId) {
        try {
            String secret = ssoSecretService.reveal(EmbedChannelPresentation.currentTenant(),
                    EmbedChannelPresentation.trim(channelId));
            return ResponseEntity.ok(new RevealResponse(secret));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 吊销结果：{revoked}。 */
    public record RevokeResponse(boolean revoked) {
    }

    /** 立即吊销旧 SSO 密钥（没有旧密钥时返回 revoked=false，不报错——幂等）。 */
    @PostMapping({"/api/admin/v1/embed-channels/{channelId}/revoke-sso-secret-prev", "/api/open/v1/embed-channels/{channelId}/revoke-sso-secret-prev"})
    public ResponseEntity<RevokeResponse> revokeSsoSecretPrev(
            @PathVariable("channelId") String channelId) {
        try {
            boolean revoked = ssoSecretService.revoke(EmbedChannelPresentation.currentTenant(),
                    EmbedChannelPresentation.trim(channelId));
            return ResponseEntity.ok(new RevokeResponse(revoked));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
    }

    /** 预览会话：{expiresIn, sessionToken}。 */
    public record PreviewResponse(int expiresIn, String sessionToken) {
    }

    /** 预览会话签发：禁用渠道 → 403 "embed channel is disabled"（专用分支）。 */
    @PostMapping({"/api/admin/v1/embed-channels/{channelId}/preview-session", "/api/open/v1/embed-channels/{channelId}/preview-session"})
    public ResponseEntity<PreviewResponse> preview(@PathVariable("channelId") String channelId) {
        EmbedChannelService.IssueResult result;
        try {
            result = service.issuePreviewSession(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
        } catch (EmbedError e) {
            if (e.kind == EmbedError.Kind.CHANNEL_DISABLED) {
                return EmbedChannelPresentation.plainError(ChannelCode.EMBED_CHANNEL_DISABLED, 403);
            }
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
        return ResponseEntity.ok(new PreviewResponse(result.expiresIn(), result.token()));
    }

    /** 渠道统计：{sessionCount:N}。 */
    public record StatsResponse(long sessionCount) {
    }

    @GetMapping({"/api/admin/v1/embed-channels/{channelId}/stats", "/api/open/v1/embed-channels/{channelId}/stats"})
    public ResponseEntity<StatsResponse> stats(@PathVariable("channelId") String channelId) {
        try {
            service.getOwnedChannel(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
        } catch (EmbedError e) {
            throw EmbedChannelPresentation.writeMgmtError(e);
        }
        long total = sessionGate.countSessions(EmbedChannelPresentation.currentTenant(), EmbedChannelPresentation.trim(channelId));
        return ResponseEntity.ok(new StatsResponse(total));
    }

    /**
     * 嵌入来源校验策略（L9，部署侧 nginx auth_request 子请求消费）：渠道
     * allowedOrigins → {@code Content-Security-Policy: frame-ancestors …} 响应头。
     * 渠道不存在/允许所有时无头（部署侧 fail-open；挂件页自身会显示渠道无效）。
     * 子请求无租户上下文——按 id 跨租户只读，端点仅回显清单派生策略，不含租户信息。
     */
    @GetMapping("/api/v1/embed-frame-policy/{channelId}")
    public ResponseEntity<Void> framePolicy(@PathVariable("channelId") String channelId) {
        // 始终 200：auth_request 子请求 5xx 会让 nginx 对 /embed/ 整体 500（fail-closed），
        // 嵌入页不可用——内部错误降级为"不下发 CSP 头"。
        try {
            var ch = service.findAnyById(EmbedChannelPresentation.trim(channelId));
            if (ch == null) {
                return ResponseEntity.ok().build();
            }
            return EmbedChannelPresentation.framePolicyResponse(
                    EmbedFramePolicy.forAllowlist(EmbedChannelService.allowedOriginsList(ch)));
        } catch (RuntimeException e) {
            return ResponseEntity.ok().build();
        }
    }
}
