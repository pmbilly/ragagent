package com.ragagent.agentmanagement.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentConfigJson;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.agentmanagement.service.CustomAgentService;
import com.ragagent.agentmanagement.service.builtin.BuiltinAgentRegistry;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * {@link AgentLookup} 的 agentmanagement 侧实现：读路径（行查询 / 视图成形 / 推荐问题）都发生在属主域。
 *
 * <p>语义与迁移前调用方内联的实现逐一对齐：embedchannel 的 {@code ensureAgentOwned} / {@code tryAgent} /
 * {@code suggestedQuestions}（含"mapper 异常 ⇒ 视为未知"与"内建注册表兜底"两条）；im 的渠道列表
 * 可见性（{@link #hasAgentRow}：仅数据行存在，无内建兜底）与渠道列表（{@link #builtinAgentIds}）。</p>
 */
@Component
public class AgentLookupAdapter implements AgentLookup {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final CustomAgentRepository agentRepository;
    private final CustomAgentService agentService;
    private final BuiltinAgentRegistry registry;

    public AgentLookupAdapter(CustomAgentRepository agentRepository, CustomAgentService agentService,
            BuiltinAgentRegistry registry) {
        this.agentRepository = agentRepository;
        this.agentService = agentService;
        this.registry = registry;
    }

    @Override
    public boolean isAgentOwned(long tenantId, String agentId) {
        String id = agentId == null ? "" : agentId.trim();
        if (id.isEmpty()) {
            return false;
        }
        if (BuiltinAgentRegistry.isBuiltinAgentId(id)) {
            return true;
        }
        Long numeric = numericId(id);
        if (numeric == null) {
            return false;
        }
        try {
            CustomAgentEntity row = agentRepository.getByIdAndTenant(numeric, tenantId);
            // 与 hasAgentRow 同口径：显式比对租户列，不单靠 RLS（dev 超级用户会绕过 RLS）
            if (row != null && Objects.equals(row.getTenantId(), tenantId)) {
                return true;
            }
        } catch (RuntimeException e) {
            // 查询异常＝不可用 ⇒ 与"未知 agent"同归 false（调用方按各自错误语义收口）
            return false;
        }
        return false;
    }

    @Override
    public boolean hasAgentRow(long tenantId, String agentId) {
        String id = agentId == null ? "" : agentId.trim();
        if (id.isEmpty()) {
            return false;
        }
        Long numeric = numericId(id);
        if (numeric == null) {
            return false;
        }
        try {
            CustomAgentEntity row = agentRepository.getByIdAndTenant(numeric, tenantId);
            return row != null && Objects.equals(row.getTenantId(), tenantId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 外部键 → 内部 bigint；非数字且非内建返回 null（查询按"未知"处理，不抛错）。 */
    private static Long numericId(String id) {
        Long builtin = BuiltinAgentRegistry.numericId(id);
        if (builtin != null) {
            return builtin;
        }
        try {
            return IdCodec.optional(id, "agentId");
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public AgentView view(String agentId, String locale) {
        try {
            CustomAgentEntity row = agentService.getAgentById(agentId, locale).row();
            if (row == null) {
                return null;
            }
            return new AgentView(CustomAgentService.externalAgentId(row), row.getName(),
                    row.getDescription(), row.getAvatar(), row.getConfig(), row.getTenantId());
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public List<String> builtinAgentIds() {
        return registry.orderedIds();
    }

    @Override
    public Object defaultedConfig(String configJson) {
        if (configJson == null || configJson.isEmpty()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(configJson);
            if (!(node instanceof ObjectNode obj)) {
                return null;
            }
            // 边界归一：JsonNode → 纯 JDK 值（契约面口径，）
            return JsonMappers.toJavaValue(AgentConfigJson.ensureDefaults(obj));
        } catch (RuntimeException | IOException e) {
            return null;
        }
    }

    @Override
    public java.util.List<AgentLookup.SuggestedQuestion> suggestedQuestions(
            String agentId, List<String> kbIds, int limit) {
        var nodes = agentService.getSuggestedQuestions(agentId, kbIds, null, null, limit, null);
        List<AgentLookup.SuggestedQuestion> out = new ArrayList<>();
        for (JsonNode node : nodes) {
            out.add(new AgentLookup.SuggestedQuestion(
                    node.path("question").asText(""),
                    node.path("source").asText(""),
                    node.hasNonNull("knowledgeBaseId")
                            ? node.path("knowledgeBaseId").asText("") : null));
        }
        return out;
    }
}
