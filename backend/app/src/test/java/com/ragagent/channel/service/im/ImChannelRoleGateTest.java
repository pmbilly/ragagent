package com.ragagent.channel.service.im;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 部署角色闸门：api 角色（{@code ragagent.worker-enabled=false}）不得拉起 IM 长连接。
 *
 * <p>判据来自拆分部署的失败形态——api 多副本各自建连会重复收消息、白占连接与
 * leader 续期线程。闸门被删掉时本用例会以 NPE 变红（mock 的 {@code channelRuntime}
 * 为 null），因此它同时钉住"早退分支存在"与"没有提前触碰运行时"。</p>
 */
class ImChannelRoleGateTest {

    @Test
    @DisplayName("api 角色跳过渠道启动，且不触碰运行时")
    void apiRoleSkipsChannelStartup() {
        ImTurnOrchestrator orchestrator = mock(ImTurnOrchestrator.class);
        ImChannelLifecycleService service = new ImChannelLifecycleService(orchestrator, false);

        assertThatCode(service::startChannelsOnReady).doesNotThrowAnyException();
        verifyNoInteractions(orchestrator);
    }
}
