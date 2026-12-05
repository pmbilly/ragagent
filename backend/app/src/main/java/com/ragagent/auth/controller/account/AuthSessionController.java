package com.ragagent.auth.controller.account;

import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.assembler.AuthAssembler;
import com.ragagent.auth.controller.vo.AuthLoginRespVo;
import com.ragagent.auth.controller.vo.TokenPairRespVo;
import com.ragagent.auth.dto.account.AuthLoginResponse;
import com.ragagent.auth.dto.account.RefreshTokenRequest;
import com.ragagent.auth.dto.account.TokenPairResponse;
import com.ragagent.auth.dto.tenant.SwitchTenantRequest;
import com.ragagent.auth.dto.tenant.TenantResponse;
import com.ragagent.auth.service.account.LoginResult;
import com.ragagent.auth.service.account.UserSessionService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.JsonBodyErrors;
import com.ragagent.framework.web.RequestFields;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@RequestMapping("/api/admin/v1/auth")
@Tag(name = "Auth")
public class AuthSessionController {

    private static final Logger log = LoggerFactory.getLogger(AuthSessionController.class);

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
            throw BizException.of(AuthCode.AUTH_HEADER_REQUIRED, AuthCode.AUTH_HEADER_REQUIRED.httpStatus());
        }
        String[] tokenParts = authHeader.split(" ", -1);
        if (tokenParts.length != 2 || !"Bearer".equals(tokenParts[0])) {
            throw BizException.of(AuthCode.AUTH_HEADER_FORMAT_INVALID,
                    AuthCode.AUTH_HEADER_FORMAT_INVALID.httpStatus());
        }
        try {
            sessionService.logout(tokenParts[1]);
        } catch (UserSessionService.LogoutException e) {
            throw new BizException(AppError.of(AuthCode.LOGOUT_FAILED, 500).withDetails(e.getMessage()));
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
            @RequestBody(required = false) RefreshTokenRequest request) {
        log.info("Start token refresh");
        if (request == null) {
            throw AuthRequestValidator.invalidParams(AuthCode.REFRESH_PARAMS_INVALID, JsonBodyErrors.EMPTY_BODY);
        }
        if (request.refreshToken() == null || request.refreshToken().isEmpty()) {
            throw AuthRequestValidator.invalidParams(AuthCode.REFRESH_PARAMS_INVALID,
                    AuthRequestValidator.bindingError("RefreshToken", "required"));
        }
        String[] tokens;
        try {
            tokens = sessionService.refreshToken(request.refreshToken());
        } catch (UserSessionService.RefreshTokenException e) {
            throw new BizException(AppError.of(AuthCode.TOKEN_REFRESH_FAILED, 401).withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(
                AuthAssembler.INSTANCE.toTokenPairVo(new TokenPairResponse(tokens[0], tokens[1])));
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
            @RequestBody(required = false) SwitchTenantRequest request) {
        if (request == null) {
            throw AuthRequestValidator.invalidParams(AuthCode.WORKSPACE_SWITCH_PARAMS_INVALID,
                    JsonBodyErrors.EMPTY_BODY);
        }
        long tenantId = requireSwitchTenantId(request.tenantId());
        String currentRefreshToken = request.refreshToken() == null ? "" : request.refreshToken();

        LoginResult result;
        try {
            result = sessionService.switchTenantForCurrentUser(tenantId, currentRefreshToken);
        } catch (UserSessionService.NotAuthenticatedException e) {
            throw BizException.of(AuthCode.NOT_AUTHENTICATED, 401);
        } catch (UserSessionService.SwitchTenantException e) {
            throw new BizException(AppError.of(AuthCode.WORKSPACE_SWITCH_FAILED, 403).withDetails(e.getMessage()));
        }
        return ResponseEntity.ok(AuthAssembler.INSTANCE.toLoginVo(new AuthLoginResponse(result.user(),
                activeTenantResponse(result), result.memberships(), result.token(), result.refreshToken())));
    }

    private static long requireSwitchTenantId(Long tenantId) {
        if (tenantId == null || tenantId == 0) {
            throw AuthRequestValidator.invalidParams(AuthCode.WORKSPACE_SWITCH_PARAMS_INVALID,
                    AuthRequestValidator.bindingError("TenantID", "required"));
        }
        if (tenantId < 0) {
            throw AuthRequestValidator.invalidParams(AuthCode.WORKSPACE_SWITCH_PARAMS_INVALID,
                    RequestFields.outOfRange("TenantID"));
        }
        return tenantId;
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
}
