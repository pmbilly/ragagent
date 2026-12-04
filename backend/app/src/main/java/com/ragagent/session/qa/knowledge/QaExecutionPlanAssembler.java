package com.ragagent.session.qa.knowledge;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.attachment.MessageAttachmentsPrompt;
import com.ragagent.session.qa.EffectiveRetrievalConfig;
import com.ragagent.session.qa.QaRequestAssembler;
import com.ragagent.session.qa.agent.AgentResolver;
import com.ragagent.session.qa.knowledge.SessionKnowledgeQaService.KnowledgeResolution;
import com.ragagent.session.qa.knowledge.SessionKnowledgeQaService.SearchTargetView;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.PipelineBuilder;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.SummaryConfig;
import com.ragagent.session.runtime.SessionTrace;
import com.ragagent.session.support.PipelineViews;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KnowledgeQA <b>执行计划装配</b>：KB/模型/租户解析、ChatManage 装配（含 agent 覆盖与
 * freeze）与 Pipeline 选择。
 *
 * <p>职责边界：本类拥有 {@code qa.setup} span 的完整生命周期（开始于解析前、
 * 收尾于装配完成）；不拥有请求级上下文（{@code SessionLookupScope} 标记与取消探针
 * ThreadLocal 的属主是门面入口）。装配顺序固定：KB/模型解析 → ChatManage 装配 → Pipeline 选择。</p>
 */
@Component
final class QaExecutionPlanAssembler {

    private static final Logger log = LoggerFactory.getLogger(QaExecutionPlanAssembler.class);

    private final ConversationProperties cfg;
    private final ModelCatalogReader modelCatalog;
    private final AgentResolver agentResolver;
    private final SessionQaResolution resolution;
    private final QaWebSearchParams webSearchParams;
    private final TenantConfigLookup tenantService;

    QaExecutionPlanAssembler(ConversationProperties cfg, ModelCatalogReader modelCatalog,
            AgentResolver agentResolver, SessionQaResolution resolution,
            QaWebSearchParams webSearchParams, TenantConfigLookup tenantService) {
        this.cfg = cfg;
        this.modelCatalog = modelCatalog;
        this.agentResolver = agentResolver;
        this.resolution = resolution;
        this.webSearchParams = webSearchParams;
        this.tenantService = tenantService;
    }

    /** 装配执行计划：解析 → ChatManage（freeze）→ Pipeline 选择 → setup span 收尾。 */
    QaExecutionPlan assemble(QaRequestAssembler.QaRequest req, EventBusInterface eventBus) {
        agentResolver.resolveInto(req);
        String sessionId = IdCodec.format(req.session.getId());
        log.info("Knowledge base question answering parameters, session ID: {}, query: {}, webSearchEnabled: {}",
                sessionId, req.query, req.webSearchEnabled);

        // qa.setup span 包住请求装配段（KB/模型解析、检索目标构建、
        // agent 覆盖应用）——补上 trace 开始到首个阶段观测之间的可见空档
        SessionTrace.SpanHandle setupSpan =
                SessionTrace.start(
                                "qa.setup", null,
                                Map.of("sessionId", sessionId == null ? "" : sessionId));

        KnowledgeResolution kb = resolution.resolveKnowledgeBases(req);
        String chatModelId = resolution.resolveChatModelId(req, kb.kbIds(), kb.knowledgeIds());
        boolean chatModelSupportsVision = resolveChatModelVision(chatModelId);
        String vlmModelId = req.agentConfig == null
                ? "" : req.agentConfig.path("vlmModelId").asText("");
        long retrievalTenantId = resolution.resolveRetrievalTenantId(req);

        List<SearchTargetView> searchTargets = buildTargets(retrievalTenantId, req, kb);
        log.info("Creating chat manage object, knowledge base IDs: {}, knowledge IDs: {}, chat model ID: {}, search targets: {}",
                kb.kbIds(), kb.knowledgeIds(), chatModelId, searchTargets.size());

        ChatManage chatManage = buildChatManage(req, sessionId, eventBus, new AssemblyInputs(
                retrievalTenantId, kb, searchTargets, chatModelId, chatModelSupportsVision,
                vlmModelId));

        boolean hasKb = QaScopeResolver.hasKnowledgeRetrievalScope(searchTargets,
                kb.kbIds(), kb.knowledgeIds());
        List<PipelineEventType> pipeline =
                selectPipeline(req, chatManage, hasKb, chatModelSupportsVision);
        log.info("Assembled pipeline ({} stages), hasKB={}, webSearch={}, history={}",
                pipeline.size(), hasKb, req.webSearchEnabled, chatManage.getMaxRounds() > 0);

        // setup span 收尾（stages / KB 列表 / 检索目标数）
        Map<String, Object> setupOutput = new LinkedHashMap<>();
        setupOutput.put("stages", pipeline.size());
        setupOutput.put("knowledge_base_ids", kb.kbIds());
        setupOutput.put("search_targets", searchTargets.size());
        setupSpan.finish(setupOutput, null, null);

        return new QaExecutionPlan(chatManage, pipeline);
    }

    /** 模型视觉能力解析（获取失败 → 保持 false）；VLM ID 由调用方按 agent 配置覆写。 */
    private boolean resolveChatModelVision(String chatModelId) {
        if (chatModelId.isEmpty()) {
            return false;
        }
        try {
            ModelRowView chatModelInfo = modelCatalog.findModel(chatModelId);
            return chatModelInfo != null && chatModelInfo.parameters() != null
                    && chatModelInfo.parameters().isSupportsVision();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 检索目标构建（失败包装 "build search targets: ..."，语义不变）。 */
    private List<SearchTargetView> buildTargets(long retrievalTenantId,
            QaRequestAssembler.QaRequest req, KnowledgeResolution kb) {
        try {
            return resolution.buildSearchTargets(retrievalTenantId, kb.kbIds(), kb.knowledgeIds(),
                    req.tagScopes);
        } catch (RuntimeException e) {
            throw new RuntimeException("build search targets: " + e.getMessage(), e);
        }
    }

    /** 解析产物收拢（检索租户/KB 范围/检索目标/模型选择/视觉路由）。 */
    private record AssemblyInputs(long retrievalTenantId, KnowledgeResolution kb,
            List<SearchTargetView> searchTargets, String chatModelId,
            boolean chatModelSupportsVision, String vlmModelId) {}

    /** ChatManage 装配链：身份/检索/模型/生成/Web 五组 + agent 覆盖 + freeze。 */
    private ChatManage buildChatManage(QaRequestAssembler.QaRequest req, String sessionId,
            EventBusInterface eventBus, AssemblyInputs inputs) {
        KnowledgeResolution kb = inputs.kb();
        List<SearchTargetView> searchTargets = inputs.searchTargets();
        // Initialize ChatManage defaults from config.yaml
        SummaryConfig summaryConfig = ChatManageFactory.summaryConfig(cfg);
        String fallbackStrategy = cfg.getFallbackStrategy();
        if (fallbackStrategy == null || fallbackStrategy.isEmpty()) {
            fallbackStrategy = "fixed";
            log.info("Fallback strategy not set, using default: {}", fallbackStrategy);
        }

        ChatManage chatManage = ChatManageFactory.create(req, sessionId,
                inputs.retrievalTenantId(), eventBus);
        ChatManageFactory.applyRetrieval(chatManage, kb, searchTargets, cfg);
        // 在 AgentConfigJson.ensureDefaults 之前解析，统一应用 → 租户 → Agent 的优先级。
        EffectiveRetrievalConfig.resolve(cfg, tenantService, inputs.retrievalTenantId(), req.agentConfig)
                .applyTo(chatManage);
        ChatManageFactory.applyModel(chatManage, inputs.chatModelId(), summaryConfig,
                inputs.chatModelSupportsVision(), inputs.vlmModelId());
        ChatManageFactory.applyGeneration(chatManage, cfg, fallbackStrategy);
        ChatManageFactory.applyWeb(chatManage, req, inputs.retrievalTenantId(), webSearchParams);
        // 其余 custom agent 覆盖（提示词、生成、历史等）保持原装配点。
        resolution.applyAgentOverridesToChatManage(req, chatManage);
        chatManage.freeze();
        return chatManage;
    }

    /** Pipeline 选择：纯聊天（含 userContent 拼接）/ RAG 动态组装。 */
    private List<PipelineEventType> selectPipeline(QaRequestAssembler.QaRequest req,
            ChatManage chatManage, boolean hasKb, boolean chatModelSupportsVision) {
        boolean needsRag = hasKb || req.webSearchEnabled;
        boolean hasHistory = chatManage.getMaxRounds() > 0;

        if (!needsRag) {
            // Pure chat — no retrieval needed.
            String userContent = req.query;
            if (!req.imageDescription.isEmpty() && !chatModelSupportsVision) {
                userContent += "\n\n[用户上传图片内容]\n" + req.imageDescription;
            }
            if (!req.quotedContext.isEmpty()) {
                userContent += "\n\n" + req.quotedContext;
            }
            if (!req.attachments.isEmpty()) {
                userContent += MessageAttachmentsPrompt.build(
                        PipelineViews.ofAttachments(req.attachments));
            }
            chatManage.getAnswer().setUserContent(userContent);

            return PipelineBuilder.builder()
                    .addIf(hasHistory, PipelineEventType.LOAD_HISTORY)
                    .add(PipelineEventType.MEMORY_RECALL)
                    .add(PipelineEventType.CHAT_COMPLETION_STREAM)
                    .build();
        }
        // RAG — dynamically assembled.
        return PipelineBuilder.builder()
                .addIf(hasHistory, PipelineEventType.LOAD_HISTORY)
                .add(PipelineEventType.MEMORY_RECALL)
                .add(PipelineEventType.QUERY_UNDERSTAND)
                .add(PipelineEventType.CHUNK_SEARCH_PARALLEL)
                .add(PipelineEventType.CHUNK_RERANK)
                .addIf(req.webSearchEnabled, PipelineEventType.WEB_FETCH)
                .add(PipelineEventType.CHUNK_MERGE)
                .add(PipelineEventType.FILTER_TOP_K)
                .addIf(chatManage.isDataAnalysisEnabled(), PipelineEventType.DATA_ANALYSIS)
                .add(PipelineEventType.INTO_CHAT_MESSAGE)
                .add(PipelineEventType.CHAT_COMPLETION_STREAM)
                .build();
    }
}
