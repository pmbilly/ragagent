package com.ragagent.auth.service.account;

import com.ragagent.auth.api.UserPreferences;
import com.ragagent.auth.domain.AuthToken;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.Membership;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.repository.AuthTokenRepository;
import com.ragagent.auth.repository.UserRepository;
import com.ragagent.auth.service.tenant.TenantMemberService;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.text.UnicodeText;
import io.jsonwebtoken.Claims;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 用户会话服务：logout / refresh / switch-tenant 的业务链、令牌签发与落库、
 * 登录响应的 membership 组装、PATCH 语义的偏好更新。
 *
 * <p>直接持有 JWT、令牌仓储、用户/成员/租户查询；失败通道异常
 * （{@code LogoutException} 等）由控制器捕获并映射为响应。</p>
 */
@Service
public class UserSessionService {

    static final Logger log = LoggerFactory.getLogger(UserSessionService.class);

    static final String TOKEN_TYPE_ACCESS = "access_token";
    public static final String TOKEN_TYPE_REFRESH = "refresh_token";

    private final JwtService jwtService;
    private final AuthTokenRepository authTokenRepo;
    private final UserRepository userRepo;
    private final TenantMemberService memberService;
    private final TenantService tenantService;
    private final LoginTenantResolver loginTenantResolver;

    public UserSessionService(JwtService jwtService,
                              AuthTokenRepository authTokenRepo,
                              UserRepository userRepo,
                              TenantMemberService memberService,
                              TenantService tenantService) {
        this.jwtService = jwtService;
        this.authTokenRepo = authTokenRepo;
        this.userRepo = userRepo;
        this.memberService = memberService;
        this.tenantService = tenantService;
        this.loginTenantResolver = new LoginTenantResolver(userRepo, tenantService, memberService);
    }

    // ── logout ───────────────────────────────────────────────────────────

    /**
     * 从（可过期的）JWT 里解出 user_id，吊销该用户全部会话。
     *
     * <p>access / refresh 两种 token 都接受——客户端不必先 refresh 再登出。</p>
     *
     * @throws LogoutException message 为服务端错误原文，由调用方映射为响应
     */
    public void logout(String tokenString) {
        String userId = userIdFromSignedToken(tokenString);
        authTokenRepo.revokeByUserId(IdCodec.required(userId, "userId"));
    }

    /** 不做 claims 校验的解析：过期令牌也能解出 user_id。 */
    private String userIdFromSignedToken(String tokenString) {
        Claims claims;
        try {
            claims = jwtService.parseSignedAllowExpired(tokenString);
        } catch (TokenValidationException e) {
            throw new LogoutException("invalid token");
        }
        Object raw = claims.get("user_id");
        if (!(raw instanceof String userId) || UnicodeText.trim(userId).isEmpty()) {
            throw new LogoutException("invalid user ID in token");
        }
        return userId;
    }

    // ── refresh ──────────────────────────────────────────────────────────

    /**
     * 用未过期的 refresh token 换一对新令牌。
     *
     * <p>旧 refresh 一律吊销（一次性使用）；新令牌按 last-active 偏好解析目标空间。</p>
     *
     * @return 长度 2 的数组：[0] access token，[1] 新 refresh token
     * @throws RefreshTokenException message 为服务端错误原文，由调用方映射为响应
     */
    public String[] refreshToken(String refreshTokenString) {
        Claims claims;
        try {
            claims = jwtService.parseSigned(refreshTokenString);
        } catch (TokenValidationException e) {
            // parseSigned 内含 exp 校验：过期与签名错误走同一分支
            throw new RefreshTokenException("invalid refresh token");
        }
        if (!JwtService.isRefreshTokenClaims(claims)) {
            throw new RefreshTokenException("not a refresh token");
        }
        Object rawUserId = claims.get("user_id");
        if (!(rawUserId instanceof String userId)) {
            throw new RefreshTokenException("invalid user ID in token");
        }

        // 记录缺失与已吊销返回同一文案：避免调用方借此探测令牌是否曾经存在
        AuthToken record = authTokenRepo.findByToken(refreshTokenString);
        if (record == null || record.isIsRevoked()) {
            throw new RefreshTokenException("refresh token is revoked");
        }
        if (!TOKEN_TYPE_REFRESH.equals(record.getTokenType())) {
            throw new RefreshTokenException("not a refresh token");
        }

        User u = getUserById(userId);
        if (u == null) {
            throw new RefreshTokenException("record not found");
        }

        // 吊销旧 refresh token（整行写回，updated_at 一并刷新）
        authTokenRepo.revoke(record);

        // 按 last-active 偏好解析空间后签发
        return generateTokens(u);
    }

    // ── switch-tenant ────────────────────────────────────────────────────

    /**
     * 以当前主体身份切换工作空间（AuthFilter 已鉴权）。
     *
     * <p>无主体抛 {@link NotAuthenticatedException}，控制器映射为
     * 401 "not authenticated"；其余失败通道见 {@link SwitchTenantException}。</p>
     */
    public LoginResult switchTenantForCurrentUser(long targetTenantId, String currentRefreshToken) {
        User user = getCurrentUser();
        if (user == null) {
            throw new NotAuthenticatedException();
        }
        try {
            return switchTenant(user, targetTenantId, currentRefreshToken);
        } catch (SwitchTenantException e) {
            log.warn("SwitchTenant failed user={} target={}", user.getId(), targetTenantId, e);
            throw e;
        }
    }

    /** 从请求上下文取当前用户（AuthFilter 已鉴权）；无主体返回 null。 */
    public User getCurrentUser() {
        String userId = TenantContext.currentUserId();
        if (userId == null || userId.isEmpty()) {
            return null;
        }
        return getUserById(userId);
    }

    /**
     * 切换工作空间并签发新令牌对。
     *
     * <p>两条顺序约束：偏好先于签发落库（200 响应必须对应持久化成功）；旧 refresh 的吊销
     * 尽力而为，失败只记日志、不拖垮切换。跨空间超管切到自己的 home 时跳过成员校验。</p>
     *
     * @throws SwitchTenantException message 为服务端错误原文，由调用方映射为响应
     */
    public LoginResult switchTenant(User user, long targetTenantId, String currentRefreshToken) {
        if (user == null) {
            throw new SwitchTenantException("user is required");
        }
        if (targetTenantId == 0) {
            throw new SwitchTenantException("target workspace ID is required");
        }

        // 跨空间超管切到自己的 home 时跳过成员校验
        if (!user.isCanAccessAllTenants() || targetTenantId == user.getTenantId()) {
            TenantMember member = memberService.getMembership(IdCodec.format(user.getId()), targetTenantId);
            if (member == null || !TenantMemberService.STATUS_ACTIVE.equals(member.getStatus())) {
                throw new SwitchTenantException("tenant membership not found");
            }
        }

        TenantRowView tenant = tenantService.getTenantById(targetTenantId);
        if (tenant == null) {
            throw new SwitchTenantException("load target workspace: record not found");
        }

        // 先落偏好再签发（200 响应必须同时是持久的落地偏好更新）
        try {
            UserPreferences patch = new UserPreferences();
            patch.setLastActiveTenantId(targetTenantId);
            UserPreferences merged = updateUserPreferences(IdCodec.format(user.getId()), patch);
            user.setPreferences(merged);
        } catch (RuntimeException e) {
            throw new SwitchTenantException("record last-active-tenant preference: " + e.getMessage(), e);
        }

        String[] tokens;
        try {
            tokens = generateTokensForTenant(user, targetTenantId);
        } catch (RuntimeException e) {
            throw new SwitchTenantException("generate tokens: " + e.getMessage(), e);
        }

        // 尽力吊销旧 refresh（失败只记日志，不拖垮切换）
        if (currentRefreshToken != null && !currentRefreshToken.isBlank()) {
            try {
                AuthToken record = authTokenRepo.findByToken(currentRefreshToken);
                if (record != null) {
                    authTokenRepo.revoke(record);
                }
            } catch (RuntimeException e) {
                log.warn("Failed to revoke previous refresh token during tenant switch", e);
            }
        }

        List<Membership> memberships = buildLoginMemberships(user, tenant);
        return new LoginResult(true, null, "Workspace switched", user, tenant, memberships,
                tokens[0], tokens[1]);
    }

    // ── 令牌签发 ─────────────────────────────────────────────────────────

    /**
     * 签发 access(24h)/refresh(7d) 并各插一条 auth_tokens（插入错误忽略，不使调用失败）。
     */
    public String[] generateTokensForTenant(User user, long activeTenantId) {
        String accessToken = jwtService.generateAccessToken(user, activeTenantId);
        String refreshToken = jwtService.generateRefreshToken(user);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        insertToken(user.getId(), accessToken, TOKEN_TYPE_ACCESS, now.plusHours(24));
        insertToken(user.getId(), refreshToken, TOKEN_TYPE_REFRESH, now.plusDays(7));
        return new String[]{accessToken, refreshToken};
    }

    /** 按登录空间解析结果签发令牌对。 */
    public String[] generateTokens(User user) {
        return generateTokensForTenant(user, loginTenantResolver.resolve(user));
    }

    /** Object 入口：控制器不 import User 时的薄适配。 */
    public String[] generateTokensFor(Object user) {
        return generateTokens((User) user);
    }

    /** 登录目标空间解析；状态机与失效自愈见 {@link LoginTenantResolver}。 */
    public long resolveLoginTenantId(User user) {
        return loginTenantResolver.resolve(user);
    }

    private void insertToken(Long userId, String tokenValue, String tokenType, OffsetDateTime expiresAt) {
        try {
            AuthToken record = new AuthToken();
            record.setUserId(userId);
            record.setToken(tokenValue);
            record.setTokenType(tokenType);
            record.setExpiresAt(expiresAt);
            authTokenRepo.insert(record);
        } catch (RuntimeException e) {
            // 落库失败不使登录失败
            log.warn("Failed to persist {} (user={})", tokenType, userId, e);
        }
    }

    // ── membership 组装 ──────────────────────────────────────────────────

    /**
     * 错误不传播：membership 查不到 → 空数组。
     * 仅 status=active 且 tenant 行存在（名字非空白）的行进入响应。
     */
    public List<Membership> buildLoginMemberships(User user, TenantRowView activeTenant) {
        if (user == null) {
            return new ArrayList<>();
        }
        List<TenantMember> rows = memberService.listByUser(IdCodec.format(user.getId()));
        if (rows.isEmpty()) {
            return new ArrayList<>();
        }
        List<Long> needsLookup = new ArrayList<>();
        for (TenantMember m : rows) {
            if (m == null || !TenantMemberService.STATUS_ACTIVE.equals(m.getStatus())) {
                continue;
            }
            if (activeTenant != null && m.getTenantId().equals(activeTenant.getId())) {
                continue;
            }
            needsLookup.add(m.getTenantId());
        }
        Map<Long, TenantRowView> tenantById = tenantService.getTenantsByIds(needsLookup);

        List<Membership> out = new ArrayList<>(rows.size());
        for (TenantMember m : rows) {
            if (m == null || !TenantMemberService.STATUS_ACTIVE.equals(m.getStatus())) {
                continue;
            }
            String name = "";
            if (activeTenant != null && m.getTenantId().equals(activeTenant.getId())) {
                name = activeTenant.getName();
            } else {
                TenantRowView t = tenantById.get(m.getTenantId());
                if (t != null) {
                    name = t.getName();
                }
            }
            // tenant 行已删除/名字空白 → 丢弃该 membership
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            out.add(new Membership(m.getTenantId(), name, m.getRole()));
        }
        return out;
    }

    // ── 偏好 ─────────────────────────────────────────────────────────────

    /**
     * PATCH 语义合并（null = 未携带，保持原值）。
     * last_active_tenant_id=0 → 清偏好。
     */
    public UserPreferences updateUserPreferences(String userId, UserPreferences patch) {
        User user = getUserById(userId);
        if (user == null) {
            throw new PreferencesException("record not found");
        }
        UserPreferences merged = user.getPreferences() != null ? user.getPreferences() : new UserPreferences();
        if (patch.getLastActiveTenantId() != null) {
            // 0 = 「忘掉我的偏好」哨兵；其余正值直接存（成员关系下次登录时校验）
            merged.setLastActiveTenantId(
                    patch.getLastActiveTenantId() == 0 ? null : patch.getLastActiveTenantId());
        }
        user.setPreferences(merged);
        user.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        userRepo.updateById(user);
        return merged;
    }

    // ── 失败通道 ─────────────────────────────────────────────────────────

    /** switch-tenant 未认证（controller 包成 401 "not authenticated"）。 */
    public static final class NotAuthenticatedException extends RuntimeException {
        public NotAuthenticatedException() {
            super("not authenticated");
        }
    }

    /** logout 的失败通道（controller 包成 500 "Logout failed"）。 */
    public static final class LogoutException extends RuntimeException {
        public LogoutException(String message) {
            super(message);
        }
    }
    /** refresh 的失败通道（controller 包成 401 "Token refresh failed"）。 */
    public static final class RefreshTokenException extends RuntimeException {
        public RefreshTokenException(String message) {
            super(message);
        }
    }
    /** switch-tenant 的失败通道（controller 包成 403 "workspace switch failed"）。 */
    public static final class SwitchTenantException extends RuntimeException {
        public SwitchTenantException(String message) {
            super(message);
        }

        public SwitchTenantException(String message, Throwable cause) {
            super(message, cause);
        }
    }
    /** 偏好更新失败：message = 服务端错误原文（controller 包成 400 BadRequest "Failed to update preferences"）。 */
    public static final class PreferencesException extends RuntimeException {
        public PreferencesException(String message) {
            super(message);
        }
    }

    // ── 内部 ─────────────────────────────────────────────────────────────

    private User getUserById(String id) {
        return userRepo.findById(IdCodec.required(id, "userId"));
    }
}
