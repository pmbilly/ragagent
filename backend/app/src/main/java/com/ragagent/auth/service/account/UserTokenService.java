package com.ragagent.auth.service.account;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import com.ragagent.auth.domain.User;
import com.ragagent.framework.persistence.IdCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 用户会话令牌：Sa-Token 双逻辑（access / refresh）的签发、校验与吊销。
 *
 * <p><b>号位</b>：access 用 {@code web} 逻辑（token 名 Authorization），
 * refresh 用 {@code web-refresh} 逻辑（独立会话空间）。两者互为不同 loginType，
 * 因此 refresh token 拿到 Bearer 通道天然校验失败——与迁移前“refresh 不能当
 * access 用”的语义一致。</p>
 *
 * <p><b>会话数据</b>：access 的 token-session 存 {@code userId/email/homeTenantId/
 * activeTenantId}；refresh 只存 {@code userId}。切换空间时新 access 携带目标
 * activeTenantId，等价迁移前 JWT 的 tenant_id claim。</p>
 *
 * <p><b>吊销</b>：登出/改密/成员移除吊销该用户全部 access 与 refresh 会话；
 * refresh 轮换额外写一条带 TTL 的“已吊销”标记，使旧 refresh 重放返回
 * “refresh token is revoked”而不是泛化的 invalid（HTTP 文案契约）。标记写
 * Sa-Token DAO（生产 Redis、测试内存），不引入新表。</p>
 */
@Service
public class UserTokenService {

    /** access 24h。 */
    public static final long ACCESS_TIMEOUT_SECONDS = 24 * 60 * 60L;
    /** refresh 7d。 */
    public static final long REFRESH_TIMEOUT_SECONDS = 7 * 24 * 60 * 60L;

    private static final String WEB_LOGIN_TYPE = "web";
    private static final String REFRESH_LOGIN_TYPE = "web-refresh";
    private static final String REVOKED_KEY_PREFIX = "ragagent:refresh-revoked:";

    private final StpLogic web;
    private final StpLogic refresh;

    public UserTokenService() {
        this.web = logic(WEB_LOGIN_TYPE, "Authorization", ACCESS_TIMEOUT_SECONDS);
        this.refresh = logic(REFRESH_LOGIN_TYPE, "X-Refresh-Token", REFRESH_TIMEOUT_SECONDS);
    }

    private static StpLogic logic(String loginType, String tokenName, long timeout) {
        StpLogic logic = new StpLogic(loginType);
        logic.setConfig(new SaTokenConfig()
                .setTokenName(tokenName)
                .setTokenPrefix("Bearer")
                .setTimeout(timeout)
                .setActiveTimeout(-1)
                .setIsConcurrent(true)
                .setIsShare(false)
                .setIsReadHeader(false)
                .setIsReadBody(false)
                .setIsReadCookie(false)
                .setIsWriteHeader(false)
                .setRightNowCreateTokenSession(true)
                .setIsPrint(false)
                .setIsLog(false));
        return logic;
    }

    // ── 签发 ─────────────────────────────────────────────────────────────

    /**
     * 签发 access + refresh 一对令牌，并在 token-session 写会话数据。
     * 调用方负责 activeTenantId 的解析（0 = tenantless）。
     */
    public String[] issue(User user, long activeTenantId) {
        String loginId = IdCodec.format(user.getId());
        String access = web.createLoginSession(loginId, parameter(ACCESS_TIMEOUT_SECONDS, WEB_LOGIN_TYPE));
        String refreshToken = refresh.createLoginSession(loginId,
                parameter(REFRESH_TIMEOUT_SECONDS, REFRESH_LOGIN_TYPE));

        long homeTenantId = user.getTenantId() == null ? 0 : user.getTenantId();
        String email = user.getEmail() == null ? "" : user.getEmail();
        tokenSession(web, access)
                .set("userId", loginId)
                .set("email", email)
                .set("homeTenantId", Long.toString(homeTenantId))
                .set("activeTenantId", Long.toString(activeTenantId));
        tokenSession(refresh, refreshToken).set("userId", loginId);
        return new String[]{access, refreshToken};
    }

    private static SaLoginParameter parameter(long timeout, String deviceType) {
        return SaLoginParameter.create()
                .setTimeout(timeout)
                .setIsConcurrent(true)
                .setIsShare(false)
                .setDeviceType(deviceType)
                .setRightNowCreateTokenSession(true);
    }

    private static SaSession tokenSession(StpLogic logic, String token) {
        SaSession session = logic.getTokenSessionByToken(token);
        if (session == null) {
            throw new IllegalStateException("token session unavailable");
        }
        return session;
    }

    // ── 校验 ─────────────────────────────────────────────────────────────

    /**
     * Bearer 通道的 access 校验。
     *
     * @throws TokenValidationException 非法/过期/refresh 误用
     */
    public AccessToken validateAccess(String token) {
        if (token == null || token.isBlank()) {
            throw new TokenValidationException("invalid token");
        }
        if (refresh.isValidToken(token)) {
            throw new TokenValidationException("refresh token cannot be used as access token");
        }
        if (!web.isValidToken(token)) {
            throw new TokenValidationException("invalid token");
        }
        Object rawLoginId = web.getLoginIdByToken(token);
        if (rawLoginId == null) {
            throw new TokenValidationException("invalid token");
        }
        SaSession session = web.getTokenSessionByToken(token);
        long activeTenantId = session == null ? 0 : parseLong(session.get("activeTenantId"));
        return new AccessToken(String.valueOf(rawLoginId), activeTenantId);
    }

    /** refresh 校验结果：loginId（token 已由调用方确认有效）。 */
    public String refreshLoginId(String token) {
        if (isRefreshRevoked(token)) {
            throw new RefreshRevokedException();
        }
        if (token == null || token.isBlank() || !refresh.isValidToken(token)) {
            throw new InvalidRefreshTokenException();
        }
        Object loginId = refresh.getLoginIdByToken(token);
        if (loginId == null) {
            throw new InvalidRefreshTokenException();
        }
        return String.valueOf(loginId);
    }

    private static long parseLong(Object raw) {
        if (raw == null) {
            return 0;
        }
        try {
            return Long.parseLong(String.valueOf(raw));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ── 吊销 ─────────────────────────────────────────────────────────────

    /**
     * 轮换/登出旧 refresh：写已吊销标记并删除该 refresh 会话。
     * 返回标记前的 loginId（token 已失效时返回 null）。
     */
    public String revokeRefresh(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String loginId = revokedMarkerValue(token);
        if (loginId == null) {
            // 只为曾真实存在的 refresh 写标记：垃圾串不占 Redis 键
            if (!refresh.isValidToken(token)) {
                return null;
            }
            Object raw = refresh.getLoginIdByToken(token);
            loginId = raw == null ? null : String.valueOf(raw);
            markRevoked(token, loginId);
        }
        refresh.logoutByTokenValue(token);
        return loginId;
    }

    /** switch-tenant 尽力吊销旧 refresh：失败只记日志由调用方处理。 */
    public void revokeRefreshQuietly(String token) {
        try {
            revokeRefresh(token);
        } catch (RuntimeException ignored) {
            // 尽力而为：旧 refresh 无效不拖垮切换
        }
    }

    /**
     * 登出：接受 access 或 refresh（含已吊销的 refresh）。
     * 行为与迁移前一致——吊销该用户全部会话。
     *
     * @return loginId；令牌完全无法识别时返回 null
     */
    public String logout(String token) {
        String loginId = null;
        if (token != null && !token.isBlank()) {
            if (web.isValidToken(token)) {
                Object raw = web.getLoginIdByToken(token);
                loginId = raw == null ? null : String.valueOf(raw);
            } else if (refresh.isValidToken(token)) {
                Object raw = refresh.getLoginIdByToken(token);
                loginId = raw == null ? null : String.valueOf(raw);
            } else {
                loginId = revokedMarkerValue(token);
            }
        }
        if (loginId == null) {
            return null;
        }
        revokeAll(loginId);
        return loginId;
    }

    /** 吊销某用户全部会话（改密/成员移除/后台重置密码）。 */
    public void revokeAll(String loginId) {
        markAllRefreshRevoked(loginId);
        web.logout(loginId);
        refresh.logout(loginId);
    }

    public void revokeAll(String loginId, boolean quiet) {
        try {
            revokeAll(loginId);
        } catch (RuntimeException e) {
            if (!quiet) {
                throw e;
            }
        }
    }

    private void markAllRefreshRevoked(String loginId) {
        List<String> values = refresh.getTokenValueListByLoginId(loginId);
        if (values == null) {
            return;
        }
        for (String value : values) {
            markRevoked(value, loginId);
        }
    }

    private static void markRevoked(String token, String loginId) {
        if (token == null || token.isBlank()) {
            return;
        }
        SaTokenDao dao = SaManager.getSaTokenDao();
        dao.set(REVOKED_KEY_PREFIX + digest(token), loginId == null ? "" : loginId,
                REFRESH_TIMEOUT_SECONDS);
    }

    private static boolean isRefreshRevoked(String token) {
        return token != null && !token.isBlank()
                && revokedMarkerValue(token) != null;
    }

    /** 标记值：loginId；未标记返回 null（空串标记表示无法定位用户）。 */
    private static String revokedMarkerValue(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        Object value = SaManager.getSaTokenDao().get(REVOKED_KEY_PREFIX + digest(token));
        return value == null ? null : String.valueOf(value);
    }

    private static String digest(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    // ── 结果与失败通道 ───────────────────────────────────────────────────

    /** access 校验结果。 */
    public record AccessToken(String loginId, long activeTenantId) {
    }

    /** refresh 已吊销（重放）。 */
    public static final class RefreshRevokedException extends RuntimeException {
        public RefreshRevokedException() {
            super("refresh token is revoked");
        }
    }

    /** refresh 非法/过期。 */
    public static final class InvalidRefreshTokenException extends RuntimeException {
        public InvalidRefreshTokenException() {
            super("invalid refresh token");
        }
    }
}
