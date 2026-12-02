package com.ragagent.agentmanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.TagScope;
import com.ragagent.agentmanagement.repository.AgentQuestionRepository;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.kb.KnowledgeBaseCatalogPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 推荐问题的范围解析：tag/KB 合并、跨租户 KB 分组与 quick-answer 能力过滤。
 *
 * <p>只做范围解析，不参与候选混合/随机序/截断；空范围以 {@code null} 返回，
 * 调用方据此只回 curated。</p>
 */
@Component
public final class SuggestionScopeResolver {

    private final AgentQuestionRepository questionRepo;
    private final KnowledgeBaseCatalogPort kbCatalog;

    public SuggestionScopeResolver(AgentQuestionRepository questionRepo,
            KnowledgeBaseCatalogPort kbCatalog) {
        this.questionRepo = questionRepo;
        this.kbCatalog = kbCatalog;
    }

    /** 解析结果：按租户分组的查询范围。 */
    public record ResolvedScope(List<String> effectiveKbIds, List<String> knowledgeIds,
            Map<Long, List<String>> tagIdsByTenant, Map<Long, List<String>> kbGroups) {}

    /**
     * 解析 tag/KB 范围；返回 {@code null} 表示没有可用知识范围（只需 curated）。
     *
     * <p>授权（{@code TenantAPIKeyScope}）由调用方在更早的位置执行，保持原有拒绝时机。</p>
     */
    public ResolvedScope resolve(ObjectNode cfg, List<String> kbIds, List<String> knowledgeIds,
            List<TagScope> tagScopes) {
        List<String> scopeTagIds = flattenTagScopeIds(tagScopes);
        List<String> tagKnowledgeBaseIds = new ArrayList<>();
        Map<Long, List<String>> tagIdsByTenant = new LinkedHashMap<>();
        List<String> mergedKnowledgeIds = knowledgeIds;
        if (!scopeTagIds.isEmpty()) {
            ResolvedTags resolved = resolveTagScopes(tagScopes);
            tagKnowledgeBaseIds = resolved.knowledgeBaseIds();
            tagIdsByTenant = resolved.tagIdsByTenant();
            mergedKnowledgeIds = mergeUnique(mergedKnowledgeIds, resolved.knowledgeIds());
            if (isEmpty(mergedKnowledgeIds) && resolved.tagIdsByTenant().isEmpty()) {
                return null;
            }
        }

        List<String> effectiveKbIds = new ArrayList<>(orEmpty(kbIds));
        if (effectiveKbIds.isEmpty() && isEmpty(mergedKnowledgeIds) && tagIdsByTenant.isEmpty()) {
            String kbMode = cfg.path("kbSelectionMode").asText("");
            switch (kbMode) {
                case "all" -> {
                    List<String> ids = new ArrayList<>();
                    boolean quickAnswer = "quick-answer".equals(cfg.path("agentMode").asText(""));
                    for (KnowledgeBaseCatalogPort.KbCapability kb : kbCatalog.listActiveCapabilities(null)) {
                        if (quickAnswer && !(kb.vector() || kb.keyword())) {
                            continue;
                        }
                        ids.add(kb.id());
                    }
                    effectiveKbIds = ids;
                }
                case "none" -> {
                    return null;
                }
                default -> {
                    JsonNode kbs = cfg.get("knowledgeBases");
                    if (kbs != null && kbs.isArray()) {
                        for (JsonNode k : kbs) {
                            effectiveKbIds.add(k.asText(""));
                        }
                    }
                }
            }
        }
        effectiveKbIds = excludeStrings(effectiveKbIds, tagKnowledgeBaseIds);
        effectiveKbIds = TenantAPIKeyScope.filterKnowledgeBases(orEmpty(kbIds), effectiveKbIds);
        if (effectiveKbIds.isEmpty() && isEmpty(mergedKnowledgeIds) && tagIdsByTenant.isEmpty()) {
            return null;
        }

        List<String> scopeKbIds = mergeUnique(effectiveKbIds, tagKnowledgeBaseIds);
        Map<Long, List<String>> kbGroups = groupKbIdsByEffectiveTenant(scopeKbIds);
        if (scopeKbIds.isEmpty()) {
            kbGroups.computeIfAbsent(currentTenantId(), k -> new ArrayList<>());
        }
        return new ResolvedScope(effectiveKbIds, orEmpty(mergedKnowledgeIds),
                tagIdsByTenant, kbGroups);
    }

    /** 本空间 KB → 调用者租户；不可达 → 静默丢弃。 */
    private Map<Long, List<String>> groupKbIdsByEffectiveTenant(List<String> kbIds) {
        Map<Long, List<String>> out = new LinkedHashMap<>();
        if (kbIds == null || kbIds.isEmpty()) {
            return out;
        }
        List<Map<String, Object>> rows = questionRepo.findKbs(kbIds);
        Map<String, Long> tenantByKb = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            tenantByKb.put((String) row.get("id"), ((Number) row.get("tenantId")).longValue());
        }
        for (String kbId : kbIds) {
            Long kbTenant = tenantByKb.get(kbId);
            if (kbTenant == null) {
                continue;
            }
            out.computeIfAbsent(kbTenant, k -> new ArrayList<>()).add(kbId);
        }
        return out;
    }

    private record ResolvedTags(List<String> knowledgeBaseIds, List<String> knowledgeIds,
            Map<Long, List<String>> tagIdsByTenant) {}

    /** tag 行校验 + knowledge 展开。 */
    private ResolvedTags resolveTagScopes(List<TagScope> scopes) {
        Map<String, List<String>> byKb = new LinkedHashMap<>();
        for (TagScope s : scopes) {
            if (s.knowledgeBaseId() == null || s.knowledgeBaseId().isEmpty()) {
                continue;
            }
            for (String tagId : s.tagIds()) {
                if (tagId == null || tagId.isEmpty()) {
                    continue;
                }
                byKb.computeIfAbsent(s.knowledgeBaseId(), k -> new ArrayList<>()).add(tagId);
            }
        }
        if (byKb.isEmpty()) {
            return new ResolvedTags(List.of(), List.of(), new LinkedHashMap<>());
        }
        Map<Long, List<String>> kbGroups = groupKbIdsByEffectiveTenant(new ArrayList<>(byKb.keySet()));
        List<String> outKbIds = new ArrayList<>();
        List<String> outKnowledgeIds = new ArrayList<>();
        Map<Long, List<String>> tagIdsByTenant = new LinkedHashMap<>();
        for (Map.Entry<Long, List<String>> g : kbGroups.entrySet()) {
            for (String kbId : g.getValue()) {
                List<String> requested = mergeUnique(null, byKb.get(kbId));
                List<Map<String, Object>> tags = questionRepo.findTags(g.getKey(), requested);
                Set<String> requestedSet = new HashSet<>(requested);
                List<String> valid = new ArrayList<>();
                for (Map<String, Object> t : tags) {
                    if (kbId.equals(t.get("knowledgeBaseId"))
                            && requestedSet.contains((String) t.get("id"))) {
                        valid.add((String) t.get("id"));
                    }
                }
                if (valid.isEmpty()) {
                    continue;
                }
                outKbIds = mergeUnique(outKbIds, List.of(kbId));
                tagIdsByTenant.computeIfAbsent(g.getKey(), k -> new ArrayList<>())
                        .addAll(mergeUnique(null, valid));
                List<String> knowledge = questionRepo.listKnowledgeIdsByTagIds(
                        g.getKey(), kbId, valid);
                outKnowledgeIds = mergeUnique(outKnowledgeIds, knowledge);
            }
        }
        return new ResolvedTags(outKbIds, outKnowledgeIds, tagIdsByTenant);
    }

    private static long currentTenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }

    private static boolean isEmpty(List<String> values) {
        return values == null || values.isEmpty();
    }

    private static List<String> orEmpty(List<String> in) {
        return in == null ? List.of() : in;
    }

    private static List<String> flattenTagScopeIds(List<TagScope> scopes) {
        List<String> ids = null;
        if (scopes != null) {
            for (TagScope s : scopes) {
                ids = mergeUnique(ids, s.tagIds());
            }
        }
        return ids == null ? List.of() : ids;
    }

    private static List<String> excludeStrings(List<String> values, List<String> excluded) {
        if (values == null || values.isEmpty() || excluded == null || excluded.isEmpty()) {
            return values == null ? List.of() : values;
        }
        Set<String> excludedSet = new HashSet<>(excluded);
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isEmpty() && !excludedSet.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    private static List<String> mergeUnique(List<String> base, List<String> extra) {
        if (extra == null || extra.isEmpty()) {
            return base;
        }
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>();
        if (base != null) {
            for (String s : base) {
                if (s == null || s.isEmpty() || seen.contains(s)) {
                    continue;
                }
                seen.add(s);
                out.add(s);
            }
        }
        for (String s : extra) {
            if (s == null || s.isEmpty() || seen.contains(s)) {
                continue;
            }
            seen.add(s);
            out.add(s);
        }
        return out;
    }
}
