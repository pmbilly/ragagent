package com.ragagent.auth.service.account;

import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.api.UserPreferences;
import com.ragagent.auth.domain.AuthToken;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.account.LoginRequest;
import com.ragagent.auth.dto.tenant.Membership;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.repository.AuthTokenRepository;
import com.ragagent.auth.repository.UserRepository;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.UserNameLookup;
import com.ragagent.framework.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 用户 service。
 *
 * 方法面：
 * - login：失败不抛异常，编码在 LoginResult.success/message
 * - validateToken：JWT 校验 + DB 撤销检查
 * - logout / refresh / switch-tenant / 登录空间解析 / 令牌签发 / membership 组装 /
 *   偏好更新 → {@link UserSessionService}（本类保留对外委托）
 *
 * bcrypt：BCryptPasswordEncoder 默认 cost=10。
 */
@Service
public class UserService implements UserNameLookup {

    static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository userRepo;
    final AuthTokenRepository authTokenRepo;
    final TenantService tenantService;
    private final SystemSettingGateway settingService;
    private final UserRegistrationService registrationService;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    final UserSessionService sessionService;
    private final JwtService jwtService;

    public UserService(UserRepository userRepo,
                       AuthTokenRepository authTokenRepo,
                       TenantService tenantService,
                       JwtService jwtService,
                       SystemSettingGateway settingService,
                       UserRegistrationService registrationService,
                       UserSessionService sessionService) {
        this.userRepo = userRepo;
        this.authTokenRepo = authTokenRepo;
        this.tenantService = tenantService;
        this.settingService = settingService;
        this.registrationService = registrationService;
        this.sessionService = sessionService;
        this.jwtService = jwtService;
    }

    // ── 登录 ─────────────────────────────────────────────────────────────

    /**
     * 登录。失败路径返回 success=false 的 LoginResult
     * （不抛异常），由 controller 决定 401。
     */
    public LoginResult login(LoginRequest req) {
        User user = getUserByEmail(req.email());
        if (user == null) {
            log.warn("Login failed: no account for email");
            return LoginResult.failure(LoginResult.Reason.INVALID_CREDENTIALS, "Invalid email or password");
        }
        if (!user.isIsActive()) {
            log.warn("User account is disabled");
            return LoginResult.failure(LoginResult.Reason.ACCOUNT_DISABLED, "Account is disabled");
        }
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            log.warn("Password verification failed");
            return LoginResult.failure(LoginResult.Reason.INVALID_CREDENTIALS, "Invalid email or password");
        }

        long resolvedTenantId = sessionService.resolveLoginTenantId(user);
        String accessToken;
        String refreshToken;
        try {
            String[] tokens = sessionService.generateTokensForTenant(user, resolvedTenantId);
            accessToken = tokens[0];
            refreshToken = tokens[1];
        } catch (RuntimeException e) {
            log.error("Failed to generate tokens", e);
            return LoginResult.failure(LoginResult.Reason.TOKEN_GENERATION_FAILED, "Login failed");
        }

        // resolvedTenantID == 0 是合法的 tenantless 身份，不算失败
        TenantRowView tenant = null;
        if (resolvedTenantId > 0) {
            tenant = tenantService.getTenantById(resolvedTenantId);
            if (tenant == null) {
                log.warn("Failed to get tenant info");
            }
        }

        List<Membership> memberships = sessionService.buildLoginMemberships(user, tenant);
        return LoginResult.success(user, tenant, memberships, accessToken, refreshToken);
    }

    // ── Token 校验（AuthFilter 通道 2 入口） ──────────────────────────────

    /**
     * 校验访问令牌（JWT 校验 + 撤销检查）。
     *
     * @return 校验通过的用户与 JWT tenant_id claim
     * @throws TokenValidationException 任一校验失败（消息 = 锁定原文）
     */
    public ValidatedToken validateToken(String tokenString) {
        Claims claims = jwtService.parseSigned(tokenString);

        Object userIdClaim = claims.get("user_id");
        if (!(userIdClaim instanceof String userId)) {
            throw new TokenValidationException("invalid user ID in token");
        }
        if (JwtService.isRefreshTokenClaims(claims)) {
            throw new TokenValidationException("refresh token cannot be used as access token");
        }
        if (JwtService.isSandboxTerminalTicketClaims(claims)) {
            throw new TokenValidationException("terminal ticket cannot be used as access token");
        }

        AuthToken tokenRecord = authTokenRepo.findByToken(tokenString);
        if (tokenRecord == null || tokenRecord.isIsRevoked()) {
            throw new TokenValidationException("token is revoked");
        }
        if (UserSessionService.TOKEN_TYPE_REFRESH.equals(tokenRecord.getTokenType())) {
            throw new TokenValidationException("refresh token cannot be used as access token");
        }

        User user = getUserById(userId);
        if (user == null) {
            // 用户记录不存在 → 同样抛 "record not found"
            throw new TokenValidationException("record not found");
        }

        long homeTenantId = user.getTenantId() == null ? 0 : user.getTenantId();
        long activeTenantId = JwtService.tenantIdFromClaims(claims, homeTenantId);
        return new ValidatedToken(user, activeTenantId);
    }

    // ── 查询 ─────────────────────────────────────────────────────────────

    /** 软删除过滤；找不到返回 null */
    public User getUserByEmail(String email) {
        return userRepo.findByEmail(email);
    }

    /**
     * 取租户内 created_at
     * 最早的用户（软删除过滤）；找不到返回 null。API Key 认证的
     * {@code attachAPIKeyAuthContext} 用它取租户首位用户身份，查不到时
     * 走合成用户兜底 {@code system-<tenantId>}。
     */
    public User getUserByTenantIdFirst(long tenantId) {
        return userRepo.findByTenantIdFirst(tenantId);
    }

    /** 软删除过滤；找不到返回 null */
    public User getUserById(String id) {
        try {
            return userRepo.findById(IdCodec.required(id, "id"));
        } catch (BizException e) {
            return null;
        }
    }

    /**
     * 批量按 id 查（map 形态，供成员/邀请列表 hydrate）。
     * 软删除过滤 → isNull(deleted_at)。
     */
    public java.util.Map<String, User> getUsersByIds(java.util.Collection<String> ids) {
        java.util.Map<String, User> out = new java.util.HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        List<Long> parsed = new ArrayList<>();
        for (String id : ids) {
            try {
                parsed.add(IdCodec.required(id, "id"));
            } catch (BizException e) {
                // 非数字 ID 不可能是本库用户；批量读按缺失处理。
            }
        }
        for (User u : userRepo.listByIds(parsed)) {
            out.put(IdCodec.format(u.getId()), u);
        }
        return out;
    }

    /** 整行写回。调用方负责设置 updatedAt（写回不会自动刷新该列）。 */
    public void updateUser(User user) {
        userRepo.updateById(user);
    }

    /**
     * tenant_id 置空写回：必须显式写 SQL NULL——⚠️ 直接写 0 会炸 FK fk_users_tenant。
     * register-by-invite 的 accept 失败修复路径专用。
     */
    public void restoreTenantless(User user) {
        user.setTenantId(null);
        user.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        userRepo.restoreTenantless(user.getId(), user.getUpdatedAt());
    }

    /** register-by-invite 修复失败时的半建号清理。 */
    public void deleteUser(String id) {
        try {
            userRepo.deleteById(IdCodec.required(id, "id"));
        } catch (BizException e) {
            // 非法 id 无可删行。
        }
    }

    // ── memberships 组装（实现随 {@link UserSessionService}） ─────────────

    /**
     * 错误不传播：membership 查不到 → 空数组。
     * 仅 status=active 且 tenant 行存在（名字非空白）的行进入响应。
     */
    public List<Membership> buildLoginMemberships(User user, TenantRowView activeTenant) {
        return sessionService.buildLoginMemberships(user, activeTenant);
    }

    // ── 注册 ─────────────────────────────────────────────────────────────

    /** provisioning 模式取值（服务端控制，不从请求 JSON 读）。 */
    public static final String PROVISIONING_CREATE_PERSONAL = "create_personal";
    public static final String PROVISIONING_TENANTLESS = "tenantless";

    /** 注册失败：Kind 定位业务码（controller 据此映射），message 仅用于日志。 */
    public static final class RegistrationException extends RuntimeException {

        /** 注册失败原因（业务码映射的唯一定位点）。 */
        public enum Kind {
            /** 缺必填字段。 */
            MISSING_FIELDS,
            /** 邮箱已被注册。 */
            EMAIL_EXISTS,
            /** 用户名已被注册。 */
            USERNAME_EXISTS,
            /** 租户供应模式不合法。 */
            PROVISIONING_INVALID,
            /** 工作区创建失败。 */
            WORKSPACE_CREATE_FAILED,
            /** 用户创建失败。 */
            USER_CREATE_FAILED,
            /** 工作区归属收尾失败。 */
            FINALISE_OWNERSHIP_FAILED,
        }

        private final Kind kind;
        private final Object[] args;

        public RegistrationException(Kind kind, String message) {
            this(kind, message, new Object[0]);
        }

        public RegistrationException(Kind kind, String message, Object... args) {
            super(message);
            this.kind = kind;
            this.args = args;
        }

        public Kind kind() {
            return kind;
        }

        /** 文案参数（如供应模式值），供业务码模板 {0} 渲染。 */
        public Object[] args() {
            return args;
        }
    }

    /** 注册用例；事务在 {@link UserRegistrationService}。 */
    public User register(String username, String email, String password, String provisioning) {
        return registrationService.register(username, email, password, provisioning);
    }

    /** 软删除过滤；找不到返回 null */
    public User getUserByUsername(String username) {
        return userRepo.findByUsername(username);
    }

    /** 从请求上下文取当前用户（AuthFilter 已鉴权）。 */
    public User getCurrentUser() {
        String userId = TenantContext.currentUserId();
        if (userId == null || userId.isEmpty()) {
            return null;
        }
        return getUserById(userId);
    }

    // ── 偏好（实现随 {@link UserSessionService}） ─────────────────────────

    /**
     * PATCH 语义合并（null = 未携带，保持原值）。
     * last_active_tenant_id=0 → 清偏好。
     */
    public UserPreferences updateUserPreferences(String userId, UserPreferences patch) {
        return sessionService.updateUserPreferences(userId, patch);
    }

    // ── 修改密码 ─────────────────────────────────────────────────────────

    /** change-password 的失败分类（controller 按此分派 HTTP 状态与文案）。 */
    public enum ChangePasswordFailure {NONE, INVALID_OLD, SAME_AS_OLD, POLICY, OTHER}

    public static final class ChangePasswordException extends RuntimeException {
        private final ChangePasswordFailure kind;

        public ChangePasswordException(ChangePasswordFailure kind, String message) {
            super(message);
            this.kind = kind;
        }

        public ChangePasswordException(ChangePasswordFailure kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }

        public ChangePasswordFailure kind() {
            return kind;
        }
    }

    /**
     * 先验旧密码（错误凭据不被策略错误掩盖）→ 新旧相同 →
     * 策略 → 落库 → 吊销全部会话。成功改密会清掉 OIDC 自动 provisioning 的
     * oidc_only_login 标记。
     */
    public void changePassword(String userId, String oldPassword, String newPassword) {
        User user = getUserById(userId);
        if (user == null) {
            throw new ChangePasswordException(ChangePasswordFailure.OTHER, "record not found");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new ChangePasswordException(ChangePasswordFailure.INVALID_OLD, "invalid old password");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new ChangePasswordException(ChangePasswordFailure.SAME_AS_OLD,
                    "new password must differ from current password");
        }
        String policyError = PasswordPolicy.validate(newPassword, complexPasswordEnabled());
        if (policyError != null) {
            throw new ChangePasswordException(ChangePasswordFailure.POLICY, policyError);
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        if (user.getPreferences() != null
                && Boolean.TRUE.equals(user.getPreferences().getOidcOnlyLogin())) {
            user.getPreferences().setOidcOnlyLogin(false);
        }
        try {
            userRepo.updateById(user);
        } catch (RuntimeException e) {
            throw new ChangePasswordException(ChangePasswordFailure.OTHER, e.getMessage(), e);
        }
        // 吊销全部会话：被偷的 token 不能活过密码轮换
        revokeTokensByUserId(userId);
    }

    /** 吊销该用户全部令牌：is_revoked=true，同时刷 updated_at。 */
    public void revokeTokensByUserId(String userId) {
        try {
            authTokenRepo.revokeByUserId(IdCodec.required(userId, "userId"));
        } catch (BizException e) {
            // 非法 id 没有可吊销的令牌。
        }
    }

    // ── Token 签发（对外，实现随 {@link UserSessionService}） ──────────────

    /** 按登录空间解析结果签发令牌对。 */
    /** Object 入口：控制器不 import User 时的薄适配。 */
    public String[] generateTokensFor(Object user) {
        return sessionService.generateTokensFor(user);
    }

    public String[] generateTokens(User user) {
        return sessionService.generateTokens(user);
    }

    // ── 工具 ──────────────────────────────────────────────────────────────

    /** 复杂密码开关的解析顺序：系统设置 > 环境变量 > 默认 false。 */
    public boolean complexPasswordEnabled() {
        return settingService.getBool(
                "auth.complex_password_enabled", "RAGAGENT_AUTH_COMPLEX_PASSWORD_ENABLED", false);
    }

    // ── UserNameLookup（B97b：非 auth 域经端口取名，不再依赖本类）─────

    @Override
    public String usernameOf(String userId) {
        if (userId == null || userId.isEmpty()) {
            return null;
        }
        var user = getUserById(userId);
        return user == null ? null : user.getUsername();
    }
}
