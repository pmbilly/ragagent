package com.ragagent.session.qa.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agenttools.api.DocChunkAssembler;
import com.ragagent.agenttools.api.GrepChunkHit;
import com.ragagent.agenttools.knowledge.GrepChunksTool;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool;
import com.ragagent.agenttools.knowledge.QueryKnowledgeGraphTool;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.knowledge.api.SearchAuth;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.ChunkPageView;
import com.ragagent.knowledge.api.chunk.GrepChunkQueryPort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.image.ImageInfoEnricher;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.api.projection.ChunkProjectionAdapter;
import com.ragagent.modelruntime.api.RankResult;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.retrieval.api.ChunkFacts;
import com.ragagent.retrieval.api.ChunkTypes;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.session.qa.EffectiveRetrievalConfig;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * {@code AgentToolBackends} 的**知识库检索簇**：知识库检索 / chunk 列举 /
 * grep / 知识图谱 / 图片富化 / rerank 模型适配等工具后端的装配与实现。
 *
 * <p>为什么单独一类：这一簇自成一条读链（KB 解析 → 混合检索 → chunk 视图 / 图谱搜索 →
 * 工具端口实现），与 wiki / web / datasource / SQL 各簇无交集；门面保留同名薄委托
 * （装配点 {@code createTool} 与契约测试直调面）。共享项按类名引用：
 * {@code AgentToolBackends.readJson}/{@code JSON}（wiki 簇也在用），故门面放宽为包内可见。</p>
 */
@Component
final class AgentToolKbBackends {

    /** chunk 列举的 text+faq 类型过滤。 */
    private static final List<String> TEXT_FAQ_TYPES = List.of(
            ChunkTypes.TEXT, ChunkTypes.FAQ);
    private final KnowledgeEntryReadPort entryRead;
    private final ChunkFaqReadPort chunkFaqRead;
    private final KnowledgeBaseReadPort kbRead;
    private final HybridSearchPort hybridSearchService;
    /** 检索阈值配置（与门面共用同一份租户配置对象）。 */
    private final ConversationProperties conversation;
    /** grep / count 回填 / 标签读取都走 knowledge api（不再直查 chunks/knowledges）。 */
    private final GrepChunkQueryPort grepQuery;

    AgentToolKbBackends(KnowledgeEntryReadPort entryRead,
                        ChunkFaqReadPort chunkFaqRead,
                        KnowledgeBaseReadPort kbRead,
                        HybridSearchPort hybridSearchService,
                        ConversationProperties conversation,
                        GrepChunkQueryPort grepQuery) {
        this.entryRead = entryRead;
        this.chunkFaqRead = chunkFaqRead;
        this.kbRead = kbRead;
        this.hybridSearchService = hybridSearchService;
        this.conversation = conversation;
        this.grepQuery = grepQuery;
    }

    /** 旧装配入口的应用级配置；请求级 Agent 链路由有效配置 overload 传入。 */
    public KnowledgeSearchTool.SearchConfig searchConfig() {
        return EffectiveRetrievalConfig.resolve(conversation, null, 0, null).toSearchConfig();
    }
    public KnowledgeSearchTool.KnowledgeSearchBackend knowledgeSearchBackend() {
        return new KnowledgeSearchTool.KnowledgeSearchBackend() {
            @Override
            public KnowledgeSearchTool.KBView getKnowledgeBaseById(String kbId) {
                KnowledgeBaseRowView kb = kbRead.getAllTenantById(kbId);
                if (kb == null) {
                    throw new RuntimeException("knowledge base not found");
                }
                return toKbView(kb);
            }

            @Override
            public List<KnowledgeSearchTool.KBView> getKnowledgeBasesByIdsUnscoped(List<String> ids) {
                List<KnowledgeSearchTool.KBView> out = new ArrayList<>();
                if (ids == null) {
                    return out;
                }
                for (String id : ids) {
                    try {
                        KnowledgeBaseRowView kb = kbRead.getAllTenantById(id);
                        if (kb != null) {
                            out.add(toKbView(kb));
                        }
                    } catch (RuntimeException ignored) {
                        // 单个 KB 查询失败不拖垮整批：异常返回空表
                    }
                }
                return out;
            }

            @Override
            public Map<String, String> resolveEmbeddingModelKeys(
                    List<KnowledgeSearchTool.KBView> kbs) {
                List<String> kbIds = new ArrayList<>();
                if (kbs != null) {
                    for (KnowledgeSearchTool.KBView v : kbs) {
                        kbIds.add(v.id());
                    }
                }
                return hybridSearchService.resolveEmbeddingModelKeys(kbIds);
            }

            @Override
            public float[] getQueryEmbedding(String kbId, String queryText) {
                return hybridSearchService.getQueryEmbedding(kbId, queryText);
            }

            @Override
            public List<KnowledgeSearchTool.SearchResultView> hybridSearch(
                    String kbId, KnowledgeSearchTool.HybridParams params) {
                SearchParams sp = new SearchParams();
                sp.setQueryText(params.queryText());
                sp.setQueryEmbedding(params.queryEmbedding());
                sp.setMatchCount(params.matchCount());
                sp.setVectorThreshold(params.vectorThreshold());
                sp.setKeywordThreshold(params.keywordThreshold());
                sp.setKnowledgeIds(params.knowledgeIDs());
                sp.setTagIds(params.tagIDs());
                sp.setScopeTagIds(params.scopeTagIDs());
                sp.setKnowledgeBaseIds(params.knowledgeBaseIDs());
                List<SearchResult> rows = hybridSearchService.hybridSearch(kbId, sp);
                List<KnowledgeSearchTool.SearchResultView> out = new ArrayList<>();
                if (rows != null) {
                    for (SearchResult r : rows) {
                        out.add(toSearchResultView(r));
                    }
                }
                return out;
            }
        };
    }
    public KnowledgeSearchTool.ChunkInfoBackend chunkInfoBackend() {
        return new KnowledgeSearchTool.ChunkInfoBackend() {
            @Override
            public ChunkFacts faqChunkById(String chunkId) {
                return ChunkProjectionAdapter.factsOf(chunkFaqRead.getChunkByIdOnly(chunkId));
            }

            @Override
            public long totalChunks(long tenantId, String knowledgeId) {
                // 对应 {@code listPagedChunksByKnowledgeId}（text+faq、enabled）的 Count 段
                return pagedChunkCount(tenantId, knowledgeId);
            }
        };
    }
    /** 补全搜索结果图片信息（工具侧 enrich 回调）。 */
    public KnowledgeSearchTool.ImageEnricher imageEnricher() {
        return (tenantId, results) -> {
            if (results == null || results.isEmpty()) {
                return;
            }
            List<String> chunkIDs = new ArrayList<>();
            Map<String, Boolean> seen = new LinkedHashMap<>();
            for (KnowledgeSearchTool.SearchResultView r : results) {
                if (r.imageInfo != null && !r.imageInfo.isEmpty()) {
                    continue;
                }
                if (!seen.containsKey(r.id)) {
                    seen.put(r.id, Boolean.TRUE);
                    chunkIDs.add(r.id);
                }
            }
            if (chunkIDs.isEmpty()) {
                return;
            }
            Map<String, String> infoMap = ImageInfoEnricher.collectImageInfoByChunkIds(
                    (tid, pids) -> ChunkProjectionAdapter.factsAll(chunkFaqRead.listChunksByParentIDs(pids)),
                    tenantId, chunkIDs);
            if (infoMap == null || infoMap.isEmpty()) {
                return;
            }
            for (KnowledgeSearchTool.SearchResultView r : results) {
                if (r.imageInfo != null && !r.imageInfo.isEmpty()) {
                    continue;
                }
                String merged = infoMap.get(r.id);
                if (merged != null) {
                    r.imageInfo = merged;
                }
            }
        };
    }
    /** Reranker.rerank → tool 的 RankResult（失败上抛，工具侧回落原序）。 */
    public static KnowledgeSearchTool.RerankerModel rerankerModel(Reranker reranker) {
        if (reranker == null) {
            return null;
        }
        return (query, passages) -> {
            List<RankResult> ranked = reranker.rerank(query, passages);
            List<KnowledgeSearchTool.RankResult> out = new ArrayList<>();
            if (ranked != null) {
                for (RankResult r : ranked) {
                    out.add(new KnowledgeSearchTool.RankResult(r.getIndex(), r.getRelevanceScore()));
                }
            }
            return out;
        };
    }
    public GrepChunksTool.GrepChunkSearch grepChunkSearch() {
        return (queries, fullKbIDs, knowledgeIDs, tagTargets, kbTenantMap) -> {
            if ((fullKbIDs == null || fullKbIDs.isEmpty())
                    && (knowledgeIDs == null || knowledgeIDs.isEmpty())
                    && (tagTargets == null || tagTargets.isEmpty())) {
                return List.of();
            }
            List<String> knowledgeIds = knowledgeIDs == null ? List.of() : knowledgeIDs;
            List<GrepChunkQueryPort.TagTarget> tagScopes = new ArrayList<>();
            if (tagTargets != null) {
                for (SearchTarget target : tagTargets) {
                    if (target == null || target.knowledgeBaseId() == null
                            || target.knowledgeBaseId().isEmpty()
                            || target.tagIds() == null || target.tagIds().isEmpty()) {
                        continue;
                    }
                    long tenantId = target.tenantId();
                    if (tenantId == 0) {
                        Long mapped = kbTenantMap == null ? null : kbTenantMap.get(target.knowledgeBaseId());
                        tenantId = mapped == null ? 0 : mapped;
                    }
                    if (tenantId == 0) {
                        continue;
                    }
                    tagScopes.add(new GrepChunkQueryPort.TagTarget(
                            target.knowledgeBaseId(), tenantId, target.tagIds()));
                }
            }
            List<GrepChunkQueryPort.KbTarget> kbScopes = new ArrayList<>();
            if (fullKbIDs != null) {
                for (String kbId : fullKbIDs) {
                    Long mapped = kbTenantMap == null ? null : kbTenantMap.get(kbId);
                    long tenantId = mapped == null ? 0 : mapped;
                    if (tenantId == 0) {
                        continue;
                    }
                    kbScopes.add(new GrepChunkQueryPort.KbTarget(kbId, tenantId));
                }
            }
            if (knowledgeIds.isEmpty() && tagScopes.isEmpty() && kbScopes.isEmpty()) {
                return List.of();
            }
            List<GrepChunkQueryPort.GrepHit> hits = grepQuery.grep(
                    new GrepChunkQueryPort.GrepScope(knowledgeIds, tagScopes, kbScopes), queries);
            List<GrepChunkHit> results = new ArrayList<>(hits.size());
            for (GrepChunkQueryPort.GrepHit hit : hits) {
                GrepChunkHit v = new GrepChunkHit();
                v.id = hit.id();
                v.content = hit.content();
                v.chunkIndex = hit.chunkIndex();
                v.knowledgeId = hit.knowledgeId();
                v.knowledgeBaseId = hit.knowledgeBaseId();
                v.chunkType = hit.chunkType();
                v.metadata = AgentToolBackends.readJson(hit.metadata());
                v.knowledgeTitle = hit.knowledgeTitle();
                results.add(v);
            }
            backfillTotalChunkCounts(results);
            return results;
        };
    }

    /** count 回填：knowledge_id → 该 knowledge 的 enabled chunk 数（knowledge api）。 */
    private void backfillTotalChunkCounts(List<GrepChunkHit> results) {
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (GrepChunkHit r : results) {
            if (r.knowledgeId != null && !r.knowledgeId.isEmpty()) {
                seen.put(r.knowledgeId, Boolean.TRUE);
            }
        }
        if (seen.isEmpty()) {
            return;
        }
        try {
            Map<String, Integer> counts = grepQuery.countEnabledChunks(new ArrayList<>(seen.keySet()));
            for (GrepChunkHit r : results) {
                Integer c = counts.get(r.knowledgeId);
                r.totalChunkCount = c == null ? 0 : c;
            }
        } catch (RuntimeException ignored) {
            // count 失败只 warn，跳过回填
        }
    }
    /** Knowledge.metadata（jsonb JsonNode）→ 工具视图的 Map 形态；非对象/null → null。 */
    private static Map<String, Object> metadataMap(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return null;
        }
        try {
            return AgentToolBackends.JSON.convertValue(node,
                    new TypeReference<Map<String, Object>>() {});
        } catch (RuntimeException e) {
            return null;
        }
    }
    public DocChunkAssembler.KnowledgeInfoReader knowledgeInfoReader() {
        return new DocChunkAssembler.KnowledgeInfoReader() {
            @Override
            public DocChunkAssembler.KnowledgeInfoRow byIdOnly(String knowledgeId) {
                KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
                if (k == null) {
                    return null;
                }
                return new DocChunkAssembler.KnowledgeInfoRow(
                        k.getId(), k.getTenantId() == null ? 0L : k.getTenantId(),
                        AgentToolBackends.nz(k.getKnowledgeBaseId()), AgentToolBackends.nz(k.getTitle()), AgentToolBackends.nz(k.getDescription()),
                        AgentToolBackends.nz(k.getType()), AgentToolBackends.nz(k.getSource()), AgentToolBackends.nz(k.getFileName()), AgentToolBackends.nz(k.getFileType()),
                        k.getFileSize() == null ? 0L : k.getFileSize(), AgentToolBackends.nz(k.getParseStatus()),
                        metadataMap(JsonMappers.toJsonNode(k.getMetadata())));
            }

            @Override
            public Map<String, List<SearchAuth.TagView>> fetchTags(List<String> knowledgeIds) {
                Map<String, List<SearchAuth.TagView>> out = new LinkedHashMap<>();
                if (knowledgeIds == null || knowledgeIds.isEmpty()) {
                    return out;
                }
                Map<String, List<String>> tags = grepQuery.tagIdsByKnowledgeIds(knowledgeIds);
                for (Map.Entry<String, List<String>> entry : tags.entrySet()) {
                    for (String tagId : entry.getValue()) {
                        out.computeIfAbsent(entry.getKey(), x -> new ArrayList<>())
                                .add(new SearchAuth.TagView(tagId));
                    }
                }
                return out;
            }
        };
    }
    /** 工具侧的 chunkById 回调（域内实体 → L1 载荷）。 */
    public Function<String, ChunkFacts> chunkById() {
        return id -> ChunkProjectionAdapter.factsOf(chunkFaqRead.getChunkByIdOnly(id));
    }
    public DocChunkAssembler.PagedChunks pagedChunks() {
        return new DocChunkAssembler.PagedChunks() {
            @Override
            public DocChunkAssembler.ChunkPage listPaged(long tenantId, String knowledgeId, int page, int pageSize) {
                return listRange(tenantId, knowledgeId,
                        Math.max(page - 1, 0) * Math.max(pageSize, 0), pageSize);
            }

            @Override
            public DocChunkAssembler.ChunkPage listRange(long tenantId, String knowledgeId, int offset, int limit) {
                ChunkPageView page1 = chunkFaqRead.listPagedChunksByKnowledgeId(
                        tenantId, knowledgeId, Math.max(offset, 0), limit,
                        TEXT_FAQ_TYPES, null, "", "", "", "", Boolean.TRUE);
                return new DocChunkAssembler.ChunkPage(ChunkProjectionAdapter.factsAll(page1.items()), page1.total());
            }
        };
    }
    /** text+faq + enabled 过滤的 count 段（{@code listPagedChunksByKnowledgeId}）。 */
    private long pagedChunkCount(long tenantId, String knowledgeId) {
        return chunkFaqRead.listPagedChunksByKnowledgeId(
                tenantId, knowledgeId, 0, 1, TEXT_FAQ_TYPES, null, "", "", "", "",
                Boolean.TRUE).total();
    }
    public DocChunkAssembler.ImageInfoCollector imageInfoCollector() {
        return (tenantId, chunkIds) -> ImageInfoEnricher.collectImageInfoByChunkIds(
                (tid, pids) -> ChunkProjectionAdapter.factsAll(chunkFaqRead.listChunksByParentIDs(pids)),
                tenantId, chunkIds);
    }
    public QueryKnowledgeGraphTool.GraphSearch graphSearch() {
        return new QueryKnowledgeGraphTool.GraphSearch() {
            @Override
            public QueryKnowledgeGraphTool.KnowledgeBaseView getKnowledgeBaseByIdUnscoped(String kbId) {
                KnowledgeBaseRowView kb = kbRead.getAllTenantById(kbId);
                if (kb == null) {
                    return null;
                }
                return new QueryKnowledgeGraphTool.KnowledgeBaseView(kb.getId(),
                        extractConfigView(JsonMappers.toJsonNode(kb.getExtractConfig())));
            }

            @Override
            public List<QueryKnowledgeGraphTool.SearchResultView> hybridSearch(
                    String kbId, String queryText, int matchCount) {
                SearchParams sp = new SearchParams();
                sp.setQueryText(queryText);
                sp.setMatchCount(matchCount);
                List<SearchResult> rows = hybridSearchService.hybridSearch(kbId, sp);
                List<QueryKnowledgeGraphTool.SearchResultView> out = new ArrayList<>();
                if (rows != null) {
                    for (SearchResult r : rows) {
                        out.add(new QueryKnowledgeGraphTool.SearchResultView(r.getId(),
                                r.getScore(), r.getContent(), r.getKnowledgeId(),
                                r.getKnowledgeBaseId(), r.getKnowledgeTitle(), r.getChunkIndex(),
                                r.getChunkType(), r.getMatchType()));
                    }
                }
                return out;
            }
        };
    }
    /** 解析抽取配置（extractConfig）的 nodes[].name / relations[].type。 */
    private static QueryKnowledgeGraphTool.ExtractConfigView extractConfigView(JsonNode cfg) {
        if (cfg == null || cfg.isNull()) {
            return null;
        }
        List<QueryKnowledgeGraphTool.GraphNodeView> nodes = new ArrayList<>();
        JsonNode n = cfg.path("nodes");
        if (n.isArray()) {
            for (JsonNode item : n) {
                nodes.add(new QueryKnowledgeGraphTool.GraphNodeView(item.path("name").asText("")));
            }
        }
        List<QueryKnowledgeGraphTool.GraphRelationView> relations = new ArrayList<>();
        JsonNode r = cfg.path("relations");
        if (r.isArray()) {
            for (JsonNode item : r) {
                relations.add(new QueryKnowledgeGraphTool.GraphRelationView(item.path("type").asText("")));
            }
        }
        return new QueryKnowledgeGraphTool.ExtractConfigView(nodes, relations);
    }
    private static KnowledgeSearchTool.KBView toKbView(KnowledgeBaseRowView kb) {
        boolean vector = false;
        boolean keyword = false;
        if (kb.getIndexingStrategy() != null) {
            vector = kb.getIndexingStrategy().vectorEnabled();
            keyword = kb.getIndexingStrategy().keywordEnabled();
        }
        return new KnowledgeSearchTool.KBView(kb.getId(), AgentToolBackends.nz(kb.getType()), vector, keyword);
    }
    private static KnowledgeSearchTool.SearchResultView toSearchResultView(SearchResult r) {
        KnowledgeSearchTool.SearchResultView v = new KnowledgeSearchTool.SearchResultView();
        v.id = AgentToolBackends.nz(r.getId());
        v.content = AgentToolBackends.nz(r.getContent());
        v.knowledgeId = AgentToolBackends.nz(r.getKnowledgeId());
        v.knowledgeBaseId = AgentToolBackends.nz(r.getKnowledgeBaseId());
        v.knowledgeTitle = AgentToolBackends.nz(r.getKnowledgeTitle());
        v.chunkIndex = r.getChunkIndex();
        v.chunkType = AgentToolBackends.nz(r.getChunkType());
        v.parentChunkId = AgentToolBackends.nz(r.getParentChunkId());
        v.imageInfo = AgentToolBackends.nz(r.getImageInfo());
        v.knowledgeCustomMetadata = AgentToolBackends.nz(r.getKnowledgeCustomMetadata());
        v.metadata = r.getMetadata();
        v.knowledgeSource = AgentToolBackends.nz(r.getKnowledgeSource());
        v.startAt = r.getStartAt();
        v.endAt = r.getEndAt();
        v.score = r.getScore();
        v.matchType = r.getMatchType();
        return v;
    }
}
