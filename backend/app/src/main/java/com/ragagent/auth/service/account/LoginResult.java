package com.ragagent.auth.service.account;

import com.ragagent.auth.domain.User;
import com.ragagent.auth.dto.tenant.Membership;
import com.ragagent.auth.dto.tenant.TenantRowView;
import java.util.List;

/**
 * 登录结果（service 层形态）。
 * 失败时 user/tenant/tokens 为 null、memberships 为 null
 * （失败路径序列化为 "memberships":null）。
 *
 * <p>失败原因由 {@link Reason} 表达（controller 据此映射业务码），
 * {@code message} 仅用于日志，不进响应。</p>
 */
public record LoginResult(
        boolean success,
        Reason reason,
        String message,
        User user,
        TenantRowView activeTenant,
        List<Membership> memberships,
        String token,
        String refreshToken) {

    /** 登录失败原因（业务码映射的唯一定位点）。 */
    public enum Reason {
        /** 邮箱或密码错误。 */
        INVALID_CREDENTIALS,
        /** 账号已被禁用。 */
        ACCOUNT_DISABLED,
        /** 令牌签发失败。 */
        TOKEN_GENERATION_FAILED,
    }

    public static LoginResult failure(Reason reason, String message) {
        return new LoginResult(false, reason, message, null, null, null, null, null);
    }

    public static LoginResult success(User user, TenantRowView activeTenant, List<Membership> memberships,
                                      String token, String refreshToken) {
        return new LoginResult(true, null, "Login successful", user, activeTenant, memberships, token, refreshToken);
    }
}
