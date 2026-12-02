package com.ragagent.agentmanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentConfigJson;
import com.ragagent.agentmanagement.api.AgentManagementCode;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.dto.CustomAgentResult;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.agentmanagement.service.builtin.BuiltinAgentRegistry;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import org.springframework.stereotype.Service;

/**
 * agent 配置读取面：行查询、缺省归一、内建注册表兜底与本地化。
 *
 * <p>独立 bean，供 {@link CustomAgentService} 与 {@link AgentSuggestedQuestions} 共同依赖，
 * 避免推荐问题流反向持有写侧 service（构造环）。</p>
 */
@Service
public class AgentReadService {

    private final CustomAgentRepository agentRepo;
    private final BuiltinAgentRegistry registry;

    public AgentReadService(CustomAgentRepository agentRepo, BuiltinAgentRegistry registry) {
        this.agentRepo = agentRepo;
        this.registry = registry;
    }

    /** 查询单个 agent（内建优先 DB，回落注册表）。config 树已补默认。 */
    public CustomAgentResult getAgentById(String id, String locale) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(AgentManagementCode.AGENT_ID_REQUIRED_LOWER, 400);
        }
        // builtin-* 是外部稳定键（非数字）；未知内建键与「按 ID 查不到」同语义 → 404。
        if (id.startsWith("builtin-") && !BuiltinAgentRegistry.isBuiltinAgentId(id)) {
            throw BizException.of(AgentManagementCode.AGENT_NOT_FOUND, 404);
        }
        long tenant = currentTenantId();
        CustomAgentEntity row = agentRepo.getByIdAndTenant(CustomAgentService.internalAgentId(id), tenant);
        if (row != null) {
            ObjectNode cfg = AgentConfigJson.ensureDefaults(AgentSuggestedQuestions.parse(row.getConfig()));
            if (BuiltinAgentRegistry.isBuiltinAgentId(id)) {
                applyLocalization(id, row, locale);
            }
            return new CustomAgentResult(row, cfg);
        }
        if (BuiltinAgentRegistry.isBuiltinAgentId(id)) {
            ObjectNode built = registry.builtinAgentConfig(id, locale);
            if (built != null) {
                return virtualAgent(built, id, tenant, true);
            }
        }
        throw BizException.of(AgentManagementCode.AGENT_NOT_FOUND, 404);
    }

    /** 响应层组合：row + 已 defaults 的 config 树。 */
    CustomAgentResult virtualAgent(ObjectNode built, String id, long tenant, boolean builtin) {
        CustomAgentEntity virtual = new CustomAgentEntity();
        virtual.setId(BuiltinAgentRegistry.numericId(id));
        virtual.setName(built.path("name").asText(""));
        virtual.setDescription(built.path("description").asText(""));
        virtual.setAvatar(built.path("avatar").asText(""));
        virtual.setBuiltin(builtin);
        virtual.setTenantId(tenant);
        // 合成行必须带上 config 字符串——运行时消费面只取 row 并重新 parse
        // row.getConfig()，不落 config 会让无 DB 行的租户拿到空配置。
        JsonNode cfgNode = built.get("config");
        if (cfgNode != null && !cfgNode.isNull()) {
            virtual.setConfig(cfgNode.toString());
        }
        return new CustomAgentResult(virtual, (ObjectNode) built.get("config"));
    }

    /** 内建 agent 本地化：YAML 的 locale name/description + avatar 无条件覆盖。 */
    void applyLocalization(String id, CustomAgentEntity row, String locale) {
        ObjectNode built = registry.builtinAgentConfig(id, locale);
        if (built == null) {
            return;
        }
        if (!built.path("name").asText("").isEmpty()) {
            row.setName(built.path("name").asText());
        }
        if (!built.path("description").asText("").isEmpty()) {
            row.setDescription(built.path("description").asText());
        }
        row.setAvatar(built.path("avatar").asText());
    }

    private static long currentTenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }
}
