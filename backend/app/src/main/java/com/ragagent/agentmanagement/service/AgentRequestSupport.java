package com.ragagent.agentmanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentManagementCode;
import com.ragagent.agentmanagement.api.TagScope;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import java.util.ArrayList;
import java.util.List;

/**
 * Agent 请求体的装配助手：动态 config 归一、API-Key KB scope 校验、tagScopes 查询参数解析。
 *
 * <p>从 {@code AgentController} 的私有静态段移出：控制器只依赖本类的 typing 结果，
 * 动态配置叶子（agent config）不上控制器签名。</p>
 */
public final class AgentRequestSupport {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private AgentRequestSupport() {
    }

    /** config 字段：null/JSON null/非对象 → 空对象。 */
    public static ObjectNode normalizeConfig(JsonNode cfg) {
        return cfg == null || cfg.isNull() || !cfg.isObject()
                ? MAPPER.createObjectNode() : (ObjectNode) cfg;
    }

    /** API-Key 受限 scope 的 KB 白名单校验。 */
    public static void authorizeKnowledgeScope(ObjectNode cfg) {
        TenantAPIKeyScope scope = APIKeyScopeContext.current();
        if (scope == null || !scope.isKnowledgeBaseRestricted()) {
            return;
        }
        String mode = cfg.path("kbSelectionMode").asText("").toLowerCase().trim();
        switch (mode) {
            case "none" -> {
            }
            case "all" -> throw BizException.of(AgentManagementCode.API_KEY_SCOPE_ALL_KB, 403);
            case "selected" -> TenantAPIKeyScope.authorizeKnowledgeBases(strings(cfg, "knowledgeBases"));
            default -> {
                List<String> kbs = strings(cfg, "knowledgeBases");
                if (!kbs.isEmpty()) {
                    TenantAPIKeyScope.authorizeKnowledgeBases(kbs);
                }
            }
        }
    }

    /** tagScopes 查询参数：JSON 数组（元素 {knowledgeBaseId,tagIds[]}），非法 → 400。 */
    public static List<TagScope> parseTagScopes(String raw) {
        List<TagScope> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        try {
            JsonNode arr = MAPPER.readTree(raw);
            if (!arr.isArray()) {
                throw new IllegalArgumentException("not an array");
            }
            for (JsonNode e : arr) {
                List<String> tagIds = new ArrayList<>();
                JsonNode ids = e.get("tagIds");
                if (ids != null && ids.isArray()) {
                    for (JsonNode t : ids) {
                        tagIds.add(t.asText(""));
                    }
                }
                out.add(new TagScope(
                        e.path("knowledgeBaseId").asText(""), tagIds));
            }
        } catch (Exception ex) {
            throw BizException.of(AgentManagementCode.TAG_SCOPES_INVALID, 400);
        }
        return out;
    }

    private static List<String> strings(ObjectNode cfg, String field) {
        List<String> out = new ArrayList<>();
        JsonNode n = cfg.get(field);
        if (n != null && n.isArray()) {
            for (JsonNode e : n) {
                out.add(e.asText(""));
            }
        }
        return out;
    }
}
