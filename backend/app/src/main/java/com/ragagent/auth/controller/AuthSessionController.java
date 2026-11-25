package com.ragagent.auth.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.assembler.AuthAssembler;
import com.ragagent.auth.controller.vo.AuthLoginRespVo;
import com.ragagent.auth.controller.vo.TokenPairRespVo;
import com.ragagent.auth.dto.AuthLoginResponse;
import com.ragagent.auth.dto.TenantResponse;
import com.ragagent.auth.dto.TokenPairResponse;
import com.ragagent.auth.service.LoginResult;
import com.ragagent.auth.service.UserSessionService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.JsonBodyErrors;
import com.ragagent.framework.web.RequestFields;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会话端点：logout / refresh / switch-tenant 三端点与
 * refresh body 绑定（RefreshTokenRequest 随簇）、active tenant 组装、switch 请求解析。
 *
 * 端点行为：
 * - POST /auth/logout。AuthFilter 已把它列入 tenant-optional（tenantless 也可登出）。
 *   成功无响应体。
 * - POST /auth/refresh。noAuthAPI 白名单路径（无鉴权）；绑定失败 400 "Invalid refresh
 *   token request"+details，service 失败 401 "Token refresh failed"+details。
 * - POST /auth/switch-tenant。tenant-optional（tenantless 主体可调用）；绑定失败 400
 *   "Invalid workspace switch request"+details；未认证 401 "not authenticated"；
 *   service 失败 403 "workspace switch failed"+details；成功 = 登录响应同形。
 */
@RestController
@ApiResult
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class AuthSessionController {

    private static final Logger log = LoggerFactory.getLogger(AuthSessionController.class);

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final UserSessionService sessionService;

    public AuthSessionController(UserSessionService sessionService) {
        this.sessionService = sessionService;
    }

    /**
     * POST /auth/logout。AuthFilter 已把它列入 tenant-optional（tenantless 也可登出）。
     * 成功无响应体。
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        log.info("Start user logout");
        if (authHeader == null || authHeader.isEmpty()) {
            throw new BizException(AppError.validation("Authorization header is required"));
        }
        String[] tokenParts = authHeader.split(" ", -1);
        if (tokenParts.length != 2 || !"Bearer".equals(tokenParts[0])) {
            throw new BizException(AppError.validation("Invalid Authorization header format"));
        }
        try {
            sessionService.logout(tokenParts[1]);
        } catch (UserSessionService.LogoutException e) {
            throw new BizException(AppError.internal("Logout failed").withDetails(e.getMessage()));
        }
        return ResponseEntity.noContent().build();
    }

    // ── refresh ──

    /**
     * POST /auth/refresh。noAuthAPI 白名单路径
     * （无鉴权）；绑定失败 400 "Invalid refresh token request"+details，
     * service 失败 401 "Token refresh failed"+details。成功体见 TokenPairRespVo。
     */
    @PostMapping("/refresh")
    public ResponseEntity<TokenPairRespVo> refreshToken(
            @RequestBody(required = false) String rawBody) {
        log.info("Start token refresh");
        RefreshTokenRequest req = bindRefreshBody(rawBody);
        if (req == null || req.refreshToken() == null || req.refreshToken().isEmpty()) {
            throw AuthRequestValidator.invalidParams("Invalid refresh token request",
                    AuthRequestValidator.bindingError("RefreshToken", "required"));
        }
        String[] tokens;
        try {
            tokens = sessionService.refreshToken(req.refreshToken());
        } catch (UserSessionService.RefreshTokenException e) {
            throw new BizException(AppError.unauthorized("Token refresh failed").withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(
                AuthAssembler.toTokenPairVo(new TokenPairResponse(tokens[0], tokens[1])));
    }

    RefreshTokenRequest bindRefreshBody(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw AuthRequestValidator.invalidParams("Invalid refresh token request", JsonBodyErrors.EMPTY_BODY);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(rawBody);
        } catch (Exception e) {
            throw AuthRequestValidator.invalidParams("Invalid refresh token request",
                    e.getMessage());
        }
        RefreshTokenRequest req = new RefreshTokenRequest();
        if (root == null || root.isNull()) {
            return req;
        }
        if (!root.isObject()) {
            throw AuthRequestValidator.invalidParams("Invalid refresh token request",
                    ToolJson.expectedObjectMessage(root));
        }
        JsonNode node = root.get("refreshToken");
        if (node == null || node.isNull() || node.isTextual()) {
            req.refreshToken = node == null || node.isNull() ? null : node.asText();
            return req;
        }
        throw AuthRequestValidator.invalidParams("Invalid refresh token request",
                RequestFields.wrongType("RefreshToken", "string", ToolJson.nodeTypeLabel(node)));
    }

    static String extractSwitchRefreshToken(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "";
        }
        try {
            JsonNode root = MAPPER.readTree(rawBody);
            JsonNode node = root == null ? null : root.get("refresh_token");
            if (node != null && node.isTextual()) {
                return node.asText();
            }
        } catch (Exception ignored) {
            // 语法错误已在 bindSwitchTenantRequest 报过
        }
        return "";
    }

    // ── switch-tenant ──

    /**
     * POST /auth/switch-tenant。tenant-optional
     * （tenantless 主体可调用，切换成功即有空间）。绑定失败 400
     * "Invalid workspace switch request"+details；未认证 401 "not authenticated"；
     * service 失败 403 "workspace switch failed"+details；成功 = 登录响应同形
     * （AuthLoginResponse，message="Workspace switched"）。
     */
    @PostMapping("/switch-tenant")
    public ResponseEntity<AuthLoginRespVo> switchTenant(
            @RequestBody(required = false) String rawBody) {
        long tenantId = bindSwitchTenantRequest(rawBody);
        String currentRefreshToken = extractSwitchRefreshToken(rawBody);

        LoginResult result;
        try {
            result = sessionService.switchTenantForCurrentUser(tenantId, currentRefreshToken);
        } catch (UserSessionService.NotAuthenticatedException e) {
            throw new BizException(AppError.unauthorized("not authenticated"));
        } catch (UserSessionService.SwitchTenantException e) {
            throw new BizException(AppError.forbidden("workspace switch failed").withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(AuthAssembler.toLoginVo(new AuthLoginResponse(result.user(),
                activeTenantResponse(result), result.memberships(), result.token(), result.refreshToken())));
    }

    TenantResponse activeTenantResponse(LoginResult result) {
        if (result.activeTenant() == null) {
            return null;
        }
        String role = AuthAssembler.membershipRoleForTenant(result.memberships(),
                result.activeTenant().getId());
        return TenantResponse.from(result.activeTenant(),
                TenantRole.fromString(role).hasPermission(TenantRole.ADMIN));
    }

    long bindSwitchTenantRequest(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request", JsonBodyErrors.EMPTY_BODY);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(rawBody);
        } catch (Exception e) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    e.getMessage());
        }
        if (root == null || !root.isObject()) {
            if (root == null || root.isNull()) {
                // body=null → 绑定为缺省对象 → TenantID 为 0 触发 required
                throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                        AuthRequestValidator.bindingError("TenantID", "required"));
            }
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    ToolJson.expectedObjectMessage(root));
        }
        JsonNode idNode = root.get("tenantId");
        if (idNode == null || idNode.isNull()) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    AuthRequestValidator.bindingError("TenantID", "required"));
        }
        if (!idNode.isNumber()) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    RequestFields.wrongType("TenantID", "integer", ToolJson.nodeTypeLabel(idNode)));
        }
        // uint64：非负整数，0 也合法解析（validator required 才拒）
        BigDecimal value = idNode.decimalValue();
        if (value.scale() > 0 && value.stripTrailingZeros().scale() > 0) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    RequestFields.mustBeInteger("TenantID"));
        }
        if (value.signum() < 0 || value.compareTo(new BigDecimal("18446744073709551615")) > 0) {
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    RequestFields.outOfRange("TenantID"));
        }
        long parsed = value.longValue();
        if (parsed == 0) {
            // uint64 零值 → validator required
            throw AuthRequestValidator.invalidParams("Invalid workspace switch request",
                    AuthRequestValidator.bindingError("TenantID", "required"));
        }
        return parsed;
    }


    static final class RefreshTokenRequest {
        @JsonProperty("refreshToken")
        String refreshToken;

        String refreshToken() {
            return refreshToken;
        }
    }
}
