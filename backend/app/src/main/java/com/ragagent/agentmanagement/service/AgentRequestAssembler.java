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
 * Agent 请求体的装配器：动态 config 归一、API-Key KB scope 校验、tagScopes 查询参数解析。
 *
 * <p>从 {@code AgentController} 的私有静态段移出：控制器只依赖本类的 typing 结果，
 * 动态配置叶子（agent config）不上控制器签名。</p>
 */
public final class AgentRequestAssembler {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private AgentRequestAssembler() {
    }

    /** config 字段：null/JSON null/非对象 → 空对象；对象内的对象 ID 叶子归一为字符串。 */
    public static ObjectNode normalizeConfig(JsonNode cfg) {
        ObjectNode out = cfg == null || cfg.isNull() || !cfg.isObject()
                ? MAPPER.createObjectNode() : (ObjectNode) cfg;
        normalizeIdLeaves(out);
        return out;
    }

    /**
     * client config 中的对象 ID 叶子统一转十进制字符串（V1 的 JSON ID 契约）。
     * 数字叶子先被 JS/JSON 解析过，精度可能已丢；这里只保证落库/回显类型一致。
     */
    private static void normalizeIdLeaves(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                JsonNode value = object.get(name);
                if (isIdKey(name)) {
                    object.set(name, idAsText(value));
                } else {
                    normalizeIdLeaves(value);
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                normalizeIdLeaves(child);
            }
        }
    }

    private static boolean isIdKey(String name) {
        if (name == null || name.equals("seqId") || name.equals("tagId") || name.equals("tagIds") || name.equals("tag_ids")) {
            return false;
        }
        return name.equals("id") || name.equals("knowledgeBases") || name.equals("mcpServices")
                || name.endsWith("Id") || name.endsWith("Ids")
                || name.endsWith("_id") || name.endsWith("_ids");
    }

    private static JsonNode idAsText(JsonNode value) {
        if (value == null || value.isNull()) {
            return value;
        }
        if (value.isNumber()) {
            return MAPPER.getNodeFactory().textNode(value.asText());
        }
        if (value.isArray()) {
            var array = MAPPER.createArrayNode();
            for (JsonNode child : value) {
                array.add(child.isNumber() ? MAPPER.getNodeFactory().textNode(child.asText()) : child);
            }
            return array;
        }
        return value;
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
