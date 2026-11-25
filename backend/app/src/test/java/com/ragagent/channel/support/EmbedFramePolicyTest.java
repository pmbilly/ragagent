package com.ragagent.channel.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 嵌入来源校验的 frame-ancestors 策略：允许清单 → CSP 值的每条规则。
 */
class EmbedFramePolicyTest {

    @Test
    void missingChannelHasNoPolicy() {
        assertThat(EmbedFramePolicy.forAllowlist(null)).isEmpty();
        assertThat(EmbedFramePolicy.forAllowlist(List.of())).isEmpty();
    }

    @Test
    void wildcardAllowlistNeedsNoPolicy() {
        assertThat(EmbedFramePolicy.forAllowlist(List.of("*"))).isEmpty();
        assertThat(EmbedFramePolicy.forAllowlist(List.of("http://a.example.com", "*"))).isEmpty();
    }

    @Test
    void emptyAllowlistDeniesAllFraming() {
        assertThat(EmbedFramePolicy.forAllowlist(List.of("", "  "))).hasValue("frame-ancestors 'none'");
    }

    @Test
    void plainOriginsAreListedVerbatim() {
        assertThat(EmbedFramePolicy.forAllowlist(
                List.of("https://shop.example.com", "http://localhost:9000")))
                .hasValue("frame-ancestors 'self' https://shop.example.com http://localhost:9000");
    }

    @Test
    void wildcardSubdomainsAreKept() {
        assertThat(EmbedFramePolicy.forAllowlist(List.of("https://*.cdn.example.com")))
                .hasValue("frame-ancestors 'self' https://*.cdn.example.com");
    }

    @Test
    void blankEntriesAreDropped() {
        assertThat(EmbedFramePolicy.forAllowlist(
                List.of("https://a.example.com", "", "  ", "https://b.example.com")))
                .hasValue("frame-ancestors 'self' https://a.example.com https://b.example.com");
    }

    @Test
    void sameOriginDirectiveIsAlwaysIncluded() {
        // 控制台同源预览 iframe 加载挂件页
        assertThat(EmbedFramePolicy.forAllowlist(List.of("https://a.example.com")))
                .hasValue("frame-ancestors 'self' https://a.example.com");
    }
}
