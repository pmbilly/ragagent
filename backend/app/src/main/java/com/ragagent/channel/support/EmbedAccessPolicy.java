package com.ragagent.channel.support;

import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.support.CustomerIdentityToken.Payload;
import com.ragagent.channel.support.CustomerIdentityToken.Rejection;
import java.util.Optional;

/**
 * 登录模式 × 身份断言的换票判定（纯函数，九格矩阵表驱动测试钉死）。
 *
 * <h2>矩阵（{@code ChannelAuthModes} 三态 × 断言三态）</h2>
 * <ul>
 *   <li>{@code anonymous}：一律发匿名票；带了断言（无论有效无效）都附
 *       {@code identityRejected}——宿主能在 anonymous 渠道上发现"我多签了"；</li>
 *   <li>{@code upgradeable}：有效断言发客户票；无/无效断言发匿名票，
 *       无效时附 {@code identityRejected}——守住"不因宿主接入缺陷把聊天打挂"，但失败可见；</li>
 *   <li>{@code required}：无断言 403、无效断言 401、有效断言发客户票。</li>
 * </ul>
 *
 * <p>未配密钥的 {@code required}/{@code upgradeable} 由管理面写入口拦截（创建自动生成、
 * 更新拒绝），运行时到不了"required 却没钥匙"的状态；万一发生（密钥被清），
 * 断言验签得 {@code bad_signature} → required 落 401，fail-closed。</p>
 */
public final class EmbedAccessPolicy {

    private EmbedAccessPolicy() {
    }

    /** 调用方对身份断言的三态表达：没带 / 验签有效 / 验签无效（带原因）。 */
    public sealed interface Assertion {

        static Assertion absent() {
            return new Absent();
        }

        static Assertion valid(Payload payload) {
            return new Valid(payload);
        }

        static Assertion invalid(Rejection rejection) {
            return new Invalid(rejection);
        }

        record Absent() implements Assertion {
        }

        record Valid(Payload payload) implements Assertion {
        }

        record Invalid(Rejection rejection) implements Assertion {
        }
    }

    /** 换票被拒（required 渠道）：status 与业务码由调用方渲染成错误响应。 */
    public record TicketRejection(int status, ChannelCode code) {
    }

    /** 判定结果：发什么票（customer 主体 id）+ 是否附 identityRejected + 是否整体拒绝。 */
    public record Decision(Optional<Payload> issueCustomer, Optional<Rejection> identityRejected,
                           Optional<TicketRejection> rejection) {
    }

    /** {@code mode} 为空/未知按 anonymous（读取存量行的口径；写入侧严格校验）。 */
    public static Decision decide(String mode, boolean hasSecret, Assertion assertion) {
        String normalized = ChannelAuthModes.normalize(mode);
        return switch (normalized) {
            case ChannelAuthModes.REQUIRED -> decideRequired(assertion);
            case ChannelAuthModes.UPGRADEABLE -> decideUpgradeable(assertion);
            default -> decideAnonymous(assertion);
        };
    }

    private static Decision decideAnonymous(Assertion assertion) {
        // 匿名渠道：带了的断言一律拒绝，拒绝原因可见（宿主能发现自己多签了）
        Rejection reason = assertion instanceof Assertion.Valid v
                ? Rejection.mode_anonymous
                : (assertion instanceof Assertion.Invalid invalid ? invalid.rejection() : null);
        return new Decision(Optional.empty(),
                reason == null ? Optional.empty() : Optional.of(reason), Optional.empty());
    }

    private static Decision decideUpgradeable(Assertion assertion) {
        if (assertion instanceof Assertion.Valid valid) {
            return new Decision(Optional.of(valid.payload()), Optional.empty(), Optional.empty());
        }
        Rejection reason = assertion instanceof Assertion.Invalid invalid ? invalid.rejection() : null;
        return new Decision(Optional.empty(),
                reason == null ? Optional.empty() : Optional.of(reason), Optional.empty());
    }

    private static Decision decideRequired(Assertion assertion) {
        if (assertion instanceof Assertion.Valid valid) {
            return new Decision(Optional.of(valid.payload()), Optional.empty(), Optional.empty());
        }
        if (assertion instanceof Assertion.Absent) {
            return new Decision(Optional.empty(), Optional.empty(),
                    Optional.of(new TicketRejection(403, ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED)));
        }
        return new Decision(Optional.empty(), Optional.empty(),
                Optional.of(new TicketRejection(401, ChannelCode.TICKET_CUSTOMER_TOKEN_INVALID)));
    }
}
