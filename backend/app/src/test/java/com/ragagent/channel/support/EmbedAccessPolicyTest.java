package com.ragagent.channel.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.support.CustomerIdentityToken.Payload;
import com.ragagent.channel.support.CustomerIdentityToken.Rejection;
import org.junit.jupiter.api.Test;

/**
 * 登录模式 × 身份断言的九格矩阵：表驱动逐格钉死。
 */
class EmbedAccessPolicyTest {

    private static final Payload PAYLOAD = new Payload("u-1", "Alice", "", "", "", "", "");

    private EmbedAccessPolicy.Decision decide(String mode, boolean hasSecret,
                                              Payload payload, Rejection rejection) {
        return EmbedAccessPolicy.decide(mode, hasSecret,
                payload == null && rejection == null
                        ? EmbedAccessPolicy.Assertion.absent()
                        : (payload != null
                                ? EmbedAccessPolicy.Assertion.valid(payload)
                                : EmbedAccessPolicy.Assertion.invalid(rejection)));
    }

    // ── anonymous：任何断言都降级匿名，但拒绝可见 ──

    @Test
    void anonymousWithoutAssertionStaysAnonymousSilently() {
        var d = decide(ChannelAuthModes.ANONYMOUS, false, null, null);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.identityRejected()).isEmpty();
        assertThat(d.rejection()).isEmpty();
    }

    @Test
    void anonymousWithValidAssertionDegradesWithModeReason() {
        var d = decide(ChannelAuthModes.ANONYMOUS, true, PAYLOAD, null);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.identityRejected()).contains(Rejection.mode_anonymous);
        assertThat(d.rejection()).isEmpty();
    }

    @Test
    void anonymousWithInvalidAssertionDegradesWithOriginalReason() {
        var d = decide(ChannelAuthModes.ANONYMOUS, true, null, Rejection.expired);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.identityRejected()).contains(Rejection.expired);
        assertThat(d.rejection()).isEmpty();
    }

    // ── upgradeable：有效断言升级为客户；无效断言降级且拒绝可见 ──

    @Test
    void upgradeableWithoutAssertionStaysAnonymous() {
        var d = decide(ChannelAuthModes.UPGRADEABLE, true, null, null);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.identityRejected()).isEmpty();
    }

    @Test
    void upgradeableWithValidAssertionIssuesCustomerTicket() {
        var d = decide(ChannelAuthModes.UPGRADEABLE, true, PAYLOAD, null);
        assertThat(d.issueCustomer()).contains(PAYLOAD);
        assertThat(d.identityRejected()).isEmpty();
        assertThat(d.rejection()).isEmpty();
    }

    @Test
    void upgradeableWithInvalidAssertionDegradesWithOriginalReason() {
        var d = decide(ChannelAuthModes.UPGRADEABLE, true, null, Rejection.bad_signature);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.identityRejected()).contains(Rejection.bad_signature);
        assertThat(d.rejection()).isEmpty();
    }

    // ── required：硬门槛 ──

    @Test
    void requiredWithoutAssertionIsRejected() {
        var d = decide(ChannelAuthModes.REQUIRED, true, null, null);
        assertThat(d.rejection()).isPresent();
        assertThat(d.rejection().get().status()).isEqualTo(403);
        assertThat(d.rejection().get().code()).isEqualTo(ChannelCode.TICKET_CUSTOMER_TOKEN_REQUIRED);
        assertThat(d.issueCustomer()).isEmpty();
    }

    @Test
    void requiredWithValidAssertionIssuesCustomerTicket() {
        var d = decide(ChannelAuthModes.REQUIRED, true, PAYLOAD, null);
        assertThat(d.issueCustomer()).contains(PAYLOAD);
        assertThat(d.rejection()).isEmpty();
    }

    @Test
    void requiredWithInvalidAssertionIsUnauthorized() {
        var d = decide(ChannelAuthModes.REQUIRED, true, null, Rejection.wrong_channel);
        assertThat(d.rejection()).isPresent();
        assertThat(d.rejection().get().status()).isEqualTo(401);
        assertThat(d.rejection().get().code()).isEqualTo(ChannelCode.TICKET_CUSTOMER_TOKEN_INVALID);
    }

    // ── 空值归一：未知模式按 anonymous（存量行读取口径，写入侧另有严格校验） ──

    @Test
    void unknownModeFallsBackToAnonymous() {
        var d = decide("typo", true, null, null);
        assertThat(d.issueCustomer()).isEmpty();
        assertThat(d.rejection()).isEmpty();
    }
}
