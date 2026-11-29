package com.ragagent.session.service;

import static com.ragagent.session.service.SessionKnowledgeQaService.SearchTargetView;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.llm.api.ModelCatalogPort;
import com.ragagent.llm.api.ModelCatalogPort.ModelRowView;
import com.ragagent.llm.api.SearchResult;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.EventManager;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.plugin.PluginError;
import com.ragagent.session.runtime.SessionTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 无 LLM 的<b>知识搜索执行</b>：search_knowledge 流的装配与四阶段事件循环——
 * 自 {@code SessionKnowledgeQaService#searchKnowledge} 外提。
 *
 * <p>与 {@link QaPipelineRunner} 的语义差异刻意保留，不强行统一：本流没有进度窗口与
 * 取消探针；阶段 span 恒开（含 SEARCH_NOTHING）；管线错误走
 * {@code SessionCode.QA_PIPELINE_FAILED}/500。RetrievalConfig 读取、Rerank 选择与
 * 结果形状与外提前逐字一致。</p>
 */
final class QaKnowledgeSearchExecutor {

    private static final Logger log = LoggerFactory.getLogger(QaKnowledgeSearchExecutor.class);

    private final ConversationProperties cfg;
    private final EventManager eventManager;
    private final ModelCatalogPort modelCatalog;
    private final TenantConfigLookup tenantService;
    private final SessionQaResolution resolution;

    QaKnowledgeSearchExecutor(ConversationProperties cfg, EventManager eventManager,
            ModelCatalogPort modelCatalog, TenantConfigLookup tenantService,
            SessionQaResolution resolution) {
        this.cfg = cfg;
        this.eventManager = eventManager;
        this.modelCatalog = modelCatalog;
        this.tenantService = tenantService;
        this.resolution = resolution;
    }

    /** 搜索装配 + 四阶段执行；调用方（门面）与租户上下文不变。 */
    List<SearchResult> search(List<String> knowledgeBaseIds, List<String> knowledgeIds,
            List<QaRequestAssembler.TagScope> tagScopes, String query) {
        log.info("Start knowledge base search without LLM summary");
        Long tenantIdBoxed = TenantContext.currentTenantId();
        if (tenantIdBoxed == null) {
            throw new RuntimeException("workspace ID not found in context");
        }
        long tenantId = tenantIdBoxed;

        List<SearchTargetView> searchTargets = buildTargets(tenantId, knowledgeBaseIds,
                knowledgeIds, tagScopes);
        if (searchTargets.isEmpty()) {
            log.warn("No search targets available, returning empty results");
            return new ArrayList<>();
        }

        ChatManage chatManage = assembleChatManage(tenantId, knowledgeBaseIds, knowledgeIds,
                searchTargets, query);
        chatManage.freeze();
        return runSearchEvents(chatManage);
    }

    /** 检索目标构建（失败包装语义不变）。 */
    private List<SearchTargetView> buildTargets(long tenantId, List<String> knowledgeBaseIds,
            List<String> knowledgeIds, List<QaRequestAssembler.TagScope> tagScopes) {
        try {
            return resolution.buildSearchTargets(tenantId, knowledgeBaseIds, knowledgeIds,
                    tagScopes);
        } catch (RuntimeException e) {
            throw new RuntimeException("build search targets: " + e.getMessage(), e);
        }
    }

    /** 搜索 ChatManage 装配：RetrievalConfig 有效值 + Rerank 选择，与外提前逐字一致。 */
    private ChatManage assembleChatManage(long tenantId, List<String> knowledgeBaseIds,
            List<String> knowledgeIds, List<SearchTargetView> searchTargets, String query) {
        // Create default retrieval parameters — prefer tenant RetrievalConfig
        String userId = SessionService.sessionUserIdForLookup();
        RetrievalConfigView rc = new RetrievalConfigView(null);
        try {
            JsonNode retrieval = JsonMappers.toJsonNode(tenantService.retrievalConfig(tenantId));
            if (retrieval != null) {
                rc = new RetrievalConfigView(retrieval);
            }
        } catch (RuntimeException e) {
            // 获取失败 → 保持 null（由 GetEffective* 兜底）
        }

        ChatManage chatManage = new ChatManage();
        chatManage.setQuery(query);
        chatManage.setUserId(userId);
        // 插件从 ChatManage 取租户（无隐式上下文；与 QA 路径同源
        // retrievalTenantId 的同款赋值）——漏了它 Merge 阶段 faq_enrich/expand 全跳过，
        // knowledge-search 响应的 content 就少了前后文扩块，与既定输出契约不符。
        chatManage.setTenantId(tenantId);
        chatManage.setKnowledgeBaseIds(knowledgeBaseIds);
        chatManage.setKnowledgeIds(knowledgeIds);
        chatManage.setSearchTargets(SearchTargetView.toPipeline(searchTargets));
        chatManage.setMaxRounds(cfg.getMaxRounds());
        chatManage.setEmbeddingTopK(rc.embeddingTopK());
        chatManage.setVectorThreshold(rc.vectorThreshold());
        chatManage.setKeywordThreshold(rc.keywordThreshold());
        chatManage.setRerankTopK(rc.rerankTopK());
        chatManage.setRerankThreshold(rc.rerankThreshold());
        chatManage.getQueryPlan().setRewriteQuery(query);

        // Use rerank model from RetrievalConfig if set, otherwise first available
        String rerankModelId = resolveRerankModelId(rc);
        if (rerankModelId != null) {
            chatManage.setRerankModelId(rerankModelId);
        }
        return chatManage;
    }

    /** 配置的 Rerank 模型优先，否则取第一个可用 Rerank 类型模型。 */
    private String resolveRerankModelId(RetrievalConfigView rc) {
        if (rc.rerankModelId() != null && !rc.rerankModelId().isEmpty()) {
            return rc.rerankModelId();
        }
        try {
            for (ModelRowView model : modelCatalog.listModels()) {
                if (model == null) {
                    continue;
                }
                if ("Rerank".equals(model.type())) {
                    return model.id();
                }
            }
        } catch (RuntimeException e) {
            log.error("Failed to get models", e);
            throw e;
        }
        return null;
    }

    /** 四阶段事件循环：span 恒开（含 SEARCH_NOTHING）；错误 → QA_PIPELINE_FAILED/500。 */
    private List<SearchResult> runSearchEvents(ChatManage chatManage) {
        List<PipelineEventType> searchEvents = List.of(
                PipelineEventType.CHUNK_SEARCH,
                PipelineEventType.CHUNK_RERANK,
                PipelineEventType.CHUNK_MERGE,
                PipelineEventType.FILTER_TOP_K);

        log.info("Trigger search event list: {}", searchEvents.stream().map(PipelineEventType::key).toList());

        for (PipelineEventType event : searchEvents) {
            log.info("Starting to trigger search event: {}", event.key());
            // search_knowledge 流的阶段 span（恒开，含 SEARCH_NOTHING）
            SessionTrace.SpanHandle stageSpan =
                    SessionTrace.start(
                                    "pipeline." + event.key(), null,
                                    Map.of("event_type", event.key(),
                                            "flow", "search_knowledge"));
            PluginError err = eventManager.trigger(event, chatManage);

            // SEARCH_NOTHING 不算错误；其余带底层错误消息收尾
            String stageErr = err != null && err != PluginError.SEARCH_NOTHING
                    ? (err.cause() != null ? err.cause().getMessage() : err.description) : null;
            stageSpan.finish(null, null, stageErr);

            if (err == PluginError.SEARCH_NOTHING) {
                log.warn("Event {} triggered, search result is empty", event);
                return new ArrayList<>();
            }
            if (err != null) {
                log.error("Event triggering failed, event: {}, error type: {}, description: {}, error: {}",
                        event, err.errorType, err.description, err.cause());
                // 管线错误 → 500 内部错误，底层诊断只进日志
                throw BizException.of(SessionCode.QA_PIPELINE_FAILED, 500);
            }
            log.info("Event {} triggered successfully", event);
        }

        log.info("Knowledge base search completed, found {} results",
                chatManage.getMerged().getResults() == null ? 0 : chatManage.getMerged().getResults().size());
        return chatManage.getMerged().getResults() == null ? new ArrayList<>() : chatManage.getMerged().getResults();
    }

    /** RetrievalConfig 的读取视图（GetEffective* 兜底；自门面随方法整体搬迁）。 */
    private record RetrievalConfigView(JsonNode raw) {
        String rerankModelId() { return raw == null ? null : raw.path("rerankModelId").asText(null); }
        int embeddingTopK() { return effInt("embeddingTopK", 30); }
        double vectorThreshold() { return effDouble("vectorThreshold", 0.2); }
        double keywordThreshold() { return effDouble("keywordThreshold", 0.3); }
        int rerankTopK() { return effInt("rerankTopK", 30); }
        double rerankThreshold() { return effDouble("rerankThreshold", 0.3); }
        private int effInt(String f, int d) { return raw == null || raw.path(f).asInt(0) <= 0 ? d : raw.path(f).asInt(); }
        private double effDouble(String f, double d) {
            return raw == null || raw.path(f).asDouble(-1) < 0 ? d : raw.path(f).asDouble();
        }
    }
}
