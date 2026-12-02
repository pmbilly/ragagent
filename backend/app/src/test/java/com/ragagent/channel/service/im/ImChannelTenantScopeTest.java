package com.ragagent.channel.service.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.framework.tenant.TenantContext;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P0-4：渠道配置刷新/回调线程按渠道租户建立执行作用域。 */
class ImChannelTenantScopeTest {

    private static final long CALLER = 910001L;
    private static final long CHANNEL_TENANT = 910002L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("执行体看到渠道租户，返回后恢复调用方")
    void bodyRunsInChannelTenantAndRestoresCaller() {
        TenantContext.set(CALLER, null, null, false, null, false);
        AtomicLong seen = new AtomicLong(-1);

        ImChannelRuntime.runInChannelTenant(channel(CHANNEL_TENANT),
                () -> seen.set(TenantContext.currentTenantId()));

        assertThat(seen).hasValue(CHANNEL_TENANT);
        assertThat(TenantContext.currentTenantId()).isEqualTo(CALLER);
    }

    @Test
    @DisplayName("渠道缺租户：执行体不运行")
    void missingTenantFailsBeforeBody() {
        AtomicBoolean ran = new AtomicBoolean();
        assertThatThrownBy(() -> ImChannelRuntime.runInChannelTenant(channel(null),
                () -> ran.set(true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("归属租户");
        assertThat(ran).isFalse();
    }

    private static ImChannelEntity channel(Long tenantId) {
        ImChannelEntity channel = new ImChannelEntity();
        channel.setId("ch-1");
        channel.setTenantId(tenantId);
        return channel;
    }
}
