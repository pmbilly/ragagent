package com.ragagent.channel.service.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.channel.domain.ImChannelEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * {@link ImChannelService#setChannelAgentId} 的契约钉子（换绑校验改走 {@link AgentLookup#isAgentOwned} 后）：
 * 三条对外路径——存在/内置 ⇒ 落 id；不存在/跨租户 ⇒ {@code AgentNotFoundException}
 * （HTTP 层 400 "agent not found"）；空 id ⇒ {@code IllegalArgumentException}（400 "agent_id is required"）。
 */
class ImChannelServiceTest {

    private static ImChannelService service(AgentLookup lookup) {
        @SuppressWarnings("unchecked")
        ObjectProvider<ImChannelLifecycleService> runtime = mock(ObjectProvider.class);
        return new ImChannelService(null, lookup, runtime);
    }

    private static ImChannelEntity channel(long tenantId) {
        ImChannelEntity ch = new ImChannelEntity();
        ch.setId(1L);
        ch.setTenantId(tenantId);
        return ch;
    }

    @Test
    @DisplayName("换绑：归属校验通过 ⇒ 落 agentId；内置未物化同样可绑定；不存在 ⇒ AgentNotFoundException")
    void binding() {
        AgentLookup lookup = mock(AgentLookup.class);
        ImChannelService svc = service(lookup);

        when(lookup.isAgentOwned(13L, "a1")).thenReturn(true);
        ImChannelEntity ch = channel(13L);
        svc.setChannelAgentId(ch, "a1");
        assertEquals("a1", ch.getAgentId());

        // 内置 agent 无 DB 行也属本租户可用（与嵌入渠道同口径）
        when(lookup.isAgentOwned(13L, "builtin-quick-answer")).thenReturn(true);
        ImChannelEntity chBuiltin = channel(13L);
        svc.setChannelAgentId(chBuiltin, "builtin-quick-answer");
        assertEquals("builtin-quick-answer", chBuiltin.getAgentId());

        ImChannelEntity ch2 = channel(13L);
        assertThrows(ImChannelService.AgentNotFoundException.class,
                () -> svc.setChannelAgentId(ch2, "missing"));
    }

    @Test
    @DisplayName("换绑：空/空白 agentId ⇒ IllegalArgumentException（agent_id is required）")
    void blankRejected() {
        ImChannelService svc = service(mock(AgentLookup.class));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> svc.setChannelAgentId(channel(13L), "   "));
        assertEquals("agent_id is required", e.getMessage());
    }
}
