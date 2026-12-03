package com.ragagent.agentmanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentConfigJson;
import com.ragagent.agentmanagement.api.TagScope;
import com.ragagent.agentmanagement.dto.CustomAgentResult;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.text.DegenerateText;
import com.ragagent.framework.text.RequestLanguages;
import com.ragagent.knowledge.api.kb.KnowledgeBaseCatalogPort;
import com.ragagent.knowledge.api.kb.SuggestedQuestionQueryPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 智能体推荐问题流：按知识库/FAQ 桶轮询取问题、混合模式归并、tag 范围解析与
 * 跨租户 KB 分组。纯逻辑协作者，由 {@link CustomAgentService} 经构造器注入；
 * 范围解析在 {@link SuggestionScopeResolver}，agent 配置读取经 {@link AgentReadService}。
 */
@Component
public final class AgentSuggestedQuestions {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    static final int SUGGESTION_DEFAULT_LIMIT = 6;
    static final int SUGGESTION_MAX_LIMIT = 30;


    private final AgentReadService agentRead;
    private final SuggestedQuestionQueryPort questionQuery;
    private final KnowledgeBaseCatalogPort kbCatalog;
    private final SuggestionScopeResolver scopeResolver;

    AgentSuggestedQuestions(AgentReadService agentRead, SuggestedQuestionQueryPort questionQuery,
            KnowledgeBaseCatalogPort kbCatalog, SuggestionScopeResolver scopeResolver) {
        this.agentRead = agentRead;
        this.questionQuery = questionQuery;
        this.kbCatalog = kbCatalog;
        this.scopeResolver = scopeResolver;
    }

    /** 推荐问题入口（静态面：curated / 无范围 / FAQ+document chunk 池）。 */
    public ArrayNode getSuggestedQuestions(String agentId, List<String> kbIds,
            List<String> knowledgeIds, List<TagScope> tagScopes, int limit, String locale) {
        return getSuggestedQuestions(agentId, kbIds, knowledgeIds, tagScopes, limit, locale, true);
    }

    /**
     * 知识推荐分支：includeCurated=false
     * ——不走 starters 门/curated 收集，直接进 FAQ+document chunk 池
     * （追问建议 knowledge 模式的候选来源）。
     */
    public ArrayNode getKnowledgeSuggestedQuestions(String agentId, List<String> kbIds,
            List<String> knowledgeIds, List<TagScope> tagScopes, int limit, String locale) {
        return getSuggestedQuestions(agentId, kbIds, knowledgeIds, tagScopes, limit, locale, false);
    }

    private ArrayNode getSuggestedQuestions(String agentId, List<String> kbIds,
            List<String> knowledgeIds, List<TagScope> tagScopes, int limit, String locale,
            boolean includeCurated) {
        boolean limitProvided = limit > 0;
        if (!limitProvided) {
            limit = SUGGESTION_DEFAULT_LIMIT;
        }
        if (limit > SUGGESTION_MAX_LIMIT) {
            limit = SUGGESTION_MAX_LIMIT;
        }

        TenantAPIKeyScope.authorizeKnowledgeTargets(orEmpty(kbIds), orEmpty(knowledgeIds));
        List<String> scopeTagIds = flattenTagScopeIds(tagScopes);
        TenantAPIKeyScope.authorizeOptionalTagIds(scopeTagIds);

        CustomAgentResult agent = agentRead.getAgentById(agentId, locale);
        ObjectNode cfg = agent.config();

        List<SuggestedQuestion> curated = new ArrayList<>(); // [question, source, kbId]
        String starterMode = AgentConfigJson.SUGGESTION_KNOWLEDGE;

        JsonNode qs = cfg.get("questionSuggestions");
        boolean startersEnabled = qs != null && qs.path("starters").path("enabled").asBoolean(false);
        if (includeCurated) {
            if (!startersEnabled) {
                return MAPPER.createArrayNode();
            }
            JsonNode starters = qs.get("starters");
            if (!limitProvided && starters.path("count").asInt(0) > 0) {
                limit = starters.path("count").asInt();
            }
            String mode = starters.path("mode").asText("");
            starterMode = mode;
            boolean curatedOrHybrid = AgentConfigJson.SUGGESTION_CURATED.equals(mode)
                    || AgentConfigJson.SUGGESTION_HYBRID.equals(mode);
            JsonNode items = curatedOrHybrid ? starters.get("items") : null;
            if (items != null && items.isArray()) {
                for (JsonNode item : items) {
                    String prompt = item.asText("");
                    if (prompt.trim().isEmpty()) {
                        continue;
                    }
                    curated.add(new SuggestedQuestion(prompt, "agent_config", ""));
                }
            }
            if (AgentConfigJson.SUGGESTION_CURATED.equals(mode)) {
                return truncate(curated, limit);
            }
        }

        SuggestionScopeResolver.ResolvedScope scope =
                scopeResolver.resolve(cfg, kbIds, knowledgeIds, tagScopes);
        if (scope == null) {
            return finalize(curated, null, starterMode, limit);
        }
        List<String> effectiveKbIds = scope.effectiveKbIds();
        List<String> queryKnowledgeIds = scope.knowledgeIds();
        Map<Long, List<String>> tagIdsByTenant = scope.tagIdsByTenant();
        Map<Long, List<String>> kbGroups = scope.kbGroups();

        Set<String> seen = new HashSet<>();
        for (SuggestedQuestion q : curated) {
            seen.add(q.question());
        }
        int remaining = limit;
        int fetchLimit = Math.max(remaining * 5, 20);

        Map<String, List<SuggestedQuestion>> buckets = new LinkedHashMap<>();

        for (Map.Entry<Long, List<String>> g : kbGroups.entrySet()) {
            List<String> explicit = intersect(g.getValue(), effectiveKbIds);
            List<String> gTagIds = tagIdsByTenant.getOrDefault(g.getKey(), List.of());
            faqQuery(g.getKey(), explicit, queryKnowledgeIds, gTagIds, fetchLimit, buckets, seen);
        }
        for (Map.Entry<Long, List<String>> g : kbGroups.entrySet()) {
            List<String> explicit = intersect(g.getValue(), effectiveKbIds);
            docQuery(g.getKey(), explicit, queryKnowledgeIds, fetchLimit, buckets, seen);
        }

        // wiki fallback 未实现（类注释差异声明）；桶内/桶间随机序不进契约（golden 单元素池）
        List<SuggestedQuestion> knowledgeResult = roundRobin(buckets, limit);
        return finalize(curated, knowledgeResult, starterMode, limit);
    }

    private void faqQuery(long groupTenant, List<String> explicitKbIds, List<String> knowledgeIds,
            List<String> tagIds, int fetchLimit, Map<String, List<SuggestedQuestion>> buckets, Set<String> seen) {
        if (explicitKbIds.isEmpty() && knowledgeIds.isEmpty() && tagIds.isEmpty()) {
            return; // 三个范围全空 → 直接返回空
        }
        List<SuggestedQuestionQueryPort.QuestionCandidate> rows = questionQuery.listRecommendedFaqChunks(
                new SuggestedQuestionQueryPort.QuestionScope(
                        groupTenant, explicitKbIds, knowledgeIds, tagIds), fetchLimit);
        for (SuggestedQuestionQueryPort.QuestionCandidate row : rows) {
            String question = faqStandardQuestion(row.metadata());
            if (question == null || question.isEmpty() || seen.contains(question)) {
                continue;
            }
            seen.add(question);
            buckets.computeIfAbsent(row.knowledgeId(), k -> new ArrayList<>())
                    .add(new SuggestedQuestion(question, "faq", row.knowledgeBaseId()));
        }
    }

    private void docQuery(long groupTenant, List<String> explicitKbIds, List<String> knowledgeIds,
            int fetchLimit, Map<String, List<SuggestedQuestion>> buckets, Set<String> seen) {
        List<SuggestedQuestionQueryPort.QuestionCandidate> rows =
                questionQuery.listRecentDocumentChunksWithQuestions(
                        new SuggestedQuestionQueryPort.QuestionScope(
                                groupTenant, explicitKbIds, knowledgeIds, List.of()), fetchLimit);
        for (SuggestedQuestionQueryPort.QuestionCandidate row : rows) {
            String q = firstGeneratedQuestion(row.metadata());
            if (q == null || q.isEmpty() || seen.contains(q)) {
                continue;
            }
            seen.add(q);
            buckets.computeIfAbsent(row.knowledgeId(), k -> new ArrayList<>())
                    .add(new SuggestedQuestion(q, "document", row.knowledgeBaseId()));
        }
    }

    /** metadata jsonb → faq standardQuestion（trim）。 */
    static String faqStandardQuestion(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.readTree(metadata).path("standardQuestion").asText("").trim();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * metadata jsonb → generatedQuestions[0].question。
     *
     * <p>键名 camel（写入侧 {@code DocumentChunkMetadata} 即 camel；修复前这里读的是
     * snake {@code generated_questions}，导致推荐问题恒空）。为兼容历史存量行保留的 snake
     * 回落**已删**：那段理由属已整体作废的"兼容历史数据"类，且回落分支实测不可达
     * （产品未上线，全库无 snake 存量行）。</p>
     */
    static String firstGeneratedQuestion(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(metadata);
            JsonNode qs = root.get("generatedQuestions");
            if (qs == null || !qs.isArray() || qs.isEmpty()) {
                return null;
            }
            JsonNode first = qs.get(0);
            String q = first.isObject() ? first.path("question").asText("") : first.asText("");
            if (q == null || DegenerateText.isDegenerate(q)) {
                // 退化串（模型重复循环的历史脏数据）不进推荐池；写侧已加同一道判定，这里兜底存量
                return null;
            }
            return q;
        } catch (Exception e) {
            return null;
        }
    }

    private List<SuggestedQuestion> roundRobin(Map<String, List<SuggestedQuestion>> buckets, int limit) {
        List<String> keys = new ArrayList<>(buckets.keySet());
        Map<String, Integer> offsets = new LinkedHashMap<>();
        List<SuggestedQuestion> out = new ArrayList<>();
        boolean picked = true;
        while (out.size() < limit && picked) {
            picked = false;
            for (String key : keys) {
                if (out.size() >= limit) {
                    break;
                }
                List<SuggestedQuestion> qs = buckets.get(key);
                int idx = offsets.getOrDefault(key, 0);
                if (idx < qs.size()) {
                    out.add(qs.get(idx));
                    offsets.put(key, idx + 1);
                    picked = true;
                }
            }
        }
        return out;
    }

    /** starter 收口（curated/hybrid/knowledge 三分支）。 */
    private ArrayNode finalize(List<SuggestedQuestion> curated, List<SuggestedQuestion> knowledge, String mode,
            int limit) {
        if (limit <= 0) {
            return MAPPER.createArrayNode();
        }
        switch (mode) {
            case AgentConfigJson.SUGGESTION_CURATED:
                return truncate(curated, limit);
            case AgentConfigJson.SUGGESTION_HYBRID:
                return mergeHybrid(curated, knowledge == null ? List.of() : knowledge, limit);
            default:
                return truncate(knowledge == null ? List.of() : knowledge, limit);
        }
    }

    /** hybrid 合并：knowledge 槽 = ⌈limit/3⌉（limit>1），curated 优先。 */
    private ArrayNode mergeHybrid(List<SuggestedQuestion> curated, List<SuggestedQuestion> knowledge, int limit) {
        int knowledgeSlots = limit > 1 ? (limit + 1) / 3 : 0;
        int curatedSlots = limit - knowledgeSlots;
        List<SuggestedQuestion> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        appendFrom(curated, curatedSlots, result, seen, limit);
        appendFrom(knowledge, knowledgeSlots, result, seen, limit);
        appendFrom(curated, -1, result, seen, limit);
        appendFrom(knowledge, -1, result, seen, limit);
        ArrayNode out = MAPPER.createArrayNode();
        for (SuggestedQuestion q : result) {
            addQuestion(out, q);
        }
        return out;
    }

    private static void appendFrom(List<SuggestedQuestion> items, int max, List<SuggestedQuestion> result,
            Set<String> seen, int limit) {
        int added = 0;
        for (SuggestedQuestion item : items) {
            if (result.size() == limit || (max >= 0 && added == max)) {
                return;
            }
            String key = item.question().toLowerCase().trim();
            if (key.isEmpty() || seen.contains(key)) {
                continue;
            }
            seen.add(key);
            result.add(item);
            added++;
        }
    }

    private static void addQuestion(ArrayNode out, SuggestedQuestion q) {
        ObjectNode n = out.addObject();
        n.put("question", q.question());
        n.put("source", q.source());
        String kbId = q.knowledgeBaseId();
        if (kbId != null && !kbId.isEmpty()) {
            n.put("knowledgeBaseId", kbId);
        }
    }

    private ArrayNode truncate(List<SuggestedQuestion> questions, int limit) {
        ArrayNode out = MAPPER.createArrayNode();
        int n = Math.min(questions.size(), limit);
        for (int i = 0; i < n; i++) {
            addQuestion(out, questions.get(i));
        }
        return out;
    }


    // ── 小工具 ──

    /** 推荐池单项：问题、来源（agent_config/faq/document）、知识库 id。 */
    private record SuggestedQuestion(String question, String source, String knowledgeBaseId) {}

    public static ObjectNode parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return MAPPER.createObjectNode();
        }
        try {
            JsonNode n = MAPPER.readTree(raw);
            return n == null || n.isNull() || !n.isObject()
                    ? MAPPER.createObjectNode() : (ObjectNode) n;
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    /** system-{tenantId} 合成用户不落 created_by。 */
    public static boolean isSyntheticUserId(String uid) {
        return uid != null && uid.startsWith("system-");
    }

    public static List<String> orEmpty(List<String> in) {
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

    private static List<String> intersect(List<String> values, List<String> allowed) {
        if (values == null || values.isEmpty() || allowed == null || allowed.isEmpty()) {
            return List.of();
        }
        Set<String> allowedSet = new HashSet<>(allowed);
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isEmpty() && allowedSet.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    public static String currentLocale() {
        return RequestLanguages.defaultLanguage();
    }
}
