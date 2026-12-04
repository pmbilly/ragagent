package com.ragagent.agentmanagement.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.mapper.CustomAgentMapper;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.framework.json.JsonValues;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link AgentLookupAdapter} 的语义钉子：
 * <ul>
 *   <li>{@code hasAgentRow} 与 {@code isAgentOwned} 的分道——内建 agent 无行时前者
 *       {@code false}、后者 {@code true}（前者用于"行存在"类判定，换绑走后者）；</li>
 *   <li>{@code isAgentOwned} 对自定义行显式比对租户列（不单靠 RLS）；</li>
 *   <li>{@code defaultedConfig} 的边界：空 / 非法 JSON / 非对象 ⇒ {@code null}，
 *       合法对象 ⇒ 就地补缺省且保留原字段。</li>
 * </ul>
 */
class AgentLookupAdapterTest {

    private static CustomAgentEntity row(long id, long tenantId) {
        CustomAgentEntity e = new CustomAgentEntity();
        e.setId(id);
        e.setTenantId(tenantId);
        return e;
    }

    @Test
    @DisplayName("hasAgentRow/isAgentOwned：行在且租户匹配 ⇒ true；跨租户 ⇒ false；内建无行 ⇒ 仅 isAgentOwned true")
    void hasAgentRowSemantics() {
        CustomAgentMapper mapper = mock(CustomAgentMapper.class);
        AgentLookupAdapter adapter = new AgentLookupAdapter(new CustomAgentRepository(mapper), null, null);

        when(mapper.getByIdAndTenant(101L, 13L)).thenReturn(row(101L, 13L));
        assertTrue(adapter.hasAgentRow(13L, "101"));
        assertTrue(adapter.isAgentOwned(13L, "101"));

        // 防御性第二道：行租户列与入参不一致 ⇒ 两个方法都 false
        when(mapper.getByIdAndTenant(102L, 13L)).thenReturn(row(102L, 14L));
        assertFalse(adapter.hasAgentRow(13L, "102"));
        assertFalse(adapter.isAgentOwned(13L, "102"));

        // 内建 id 无行：hasAgentRow false；isAgentOwned 走注册表兜底 true
        assertFalse(adapter.hasAgentRow(13L, "builtin-quick-answer"));
        assertTrue(adapter.isAgentOwned(13L, "builtin-quick-answer"));

        // 空 id / 查询异常一律 false
        assertFalse(adapter.hasAgentRow(13L, "   "));
        when(mapper.getByIdAndTenant(3L, 13L)).thenThrow(new RuntimeException("db down"));
        assertFalse(adapter.hasAgentRow(13L, "3"));
        assertFalse(adapter.isAgentOwned(13L, "3"));
    }

    @Test
    @DisplayName("defaultedConfig：空/非法/非对象 ⇒ null；合法对象 ⇒ 补缺省且保留原字段")
    void defaultedConfigSemantics() {
        AgentLookupAdapter adapter = new AgentLookupAdapter(null, null, null);

        assertNull(adapter.defaultedConfig(null));
        assertNull(adapter.defaultedConfig(""));
        assertNull(adapter.defaultedConfig("{oops"));
        assertNull(adapter.defaultedConfig("[1,2]"));

        var cfg = adapter.defaultedConfig("{\"agentMode\":\"quick-answer\"}");
        assertNotNull(cfg);
        // G1-l：返回值已改纯 JDK 值 ⇒ 断言走契约侧读面 JsonValues（语义与 JsonNode 读面逐条对齐）
        assertEquals("quick-answer", JsonValues.asText(JsonValues.get(cfg, "agentMode"), ""), "原字段保留");
        assertEquals(10, JsonValues.asInt(JsonValues.get(cfg, "maxIterations"), 0), "缺省 maxIterations 已补");
        assertNotNull(JsonValues.get(cfg, "questionSuggestions"), "缺省 questionSuggestions 已补");
    }
}
