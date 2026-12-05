package com.ragagent.channel.controller.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.channel.support.EmbedRateLimiter;
import org.junit.jupiter.api.Test;

/**
 * 访客段桶键与独立计数：同 IP 多访客互不挤占、登录后升级为 customer 桶。
 */
class EmbedVisitorRateLimitTest {

    @Test
    void anonymousVisitorsUseVisitorBucket() {
        assertThat(EmbedAuthFilter.visitorBucketKey("7", "", "v-1")).isEqualTo("visitor:7:v-1");
        assertThat(EmbedAuthFilter.visitorBucketKey("7", "", "v-2")).isEqualTo("visitor:7:v-2");
    }

    @Test
    void loggedInCustomerUpgradesBucket() {
        assertThat(EmbedAuthFilter.visitorBucketKey("7", "42", "v-1"))
                .isEqualTo("customer:7:42");
    }

    @Test
    void missingVisitorHasNoBucket() {
        assertThat(EmbedAuthFilter.visitorBucketKey("7", "", "")).isEmpty();
        assertThat(EmbedAuthFilter.visitorBucketKey("7", null, null)).isEmpty();
    }

    @Test
    void visitorBucketsCountIndependently() {
        EmbedRateLimiter limiter = new EmbedRateLimiter(
                new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                        .getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class),
                false);
        assertThat(limiter.allow("visitor:7:v-1", EmbedRateLimiter.MINUTE_MILLIS, 1)).isTrue();
        assertThat(limiter.allow("visitor:7:v-2", EmbedRateLimiter.MINUTE_MILLIS, 1)).isTrue();
        assertThat(limiter.allow("visitor:7:v-1", EmbedRateLimiter.MINUTE_MILLIS, 1)).isFalse();
    }
}
