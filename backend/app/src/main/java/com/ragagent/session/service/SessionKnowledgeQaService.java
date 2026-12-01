package com.ragagent.session.service;

import static com.ragagent.session.service.QaRequestAssembler.TagScope;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.modelruntime.api.ModelContextFactory;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.EventManager;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.websearch.api.WebSearchProviderPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 知识问答 service 面（chat_pipeline 的调用方）——**兼容门面**。
 *
 * <p>检索由管线插件执行（{@code PluginSearch} → {@code PipelinePorts} 装配的检索面）；
 * web_fetch/网页抓取在 RAG 路径可用。Langfuse span 为 no-op seam，
 * span 生命周期调用点保留。</p>
 *
 * <p>三条入口流（KnowledgeQA/KnowledgeQAByEvent/SearchKnowledge）的职责已拆至内聚协作者：
 * {@link QaExecutionPlanAssembler}（执行计划装配，拥有 qa.setup span）→
 * {@link QaPipelineRunner}（事件循环/降级/取消/阶段观测）→
 * {@link QaKnowledgeSearchExecutor}（无 LLM 搜索流）。解析与降级在
 * {@link SessionQaResolution}/{@link SessionQaFallback}。</p>
 *
 * <p>门面只保留：兼容入口（公开签名不变）、请求级上下文属主
 * （{@code SessionLookupScope} 标记 + 取消探针 ThreadLocal + 清理时机）与静态工具委托。
 * 外部公开静态方法签名全部不变（实现归位 {@link QaScopeSupport}）。</p>
 */
@Service
public class SessionKnowledgeQaService {

    private static final Logger log = LoggerFactory.getLogger(SessionKnowledgeQaService.class);

    /** 解析/降级协作者（构造期装配）。 */
    final SessionQaResolution resolution;
    /** 执行计划装配（拥有 qa.setup span 生命周期）。 */
    final QaExecutionPlanAssembler planAssembler;
    /** Pipeline 事件执行。 */
    final QaPipelineRunner runner;
    /** 无 LLM 搜索流执行。 */
    final QaKnowledgeSearchExecutor searchExecutor;

    /** 模型上下文工厂（组合根 bean；测试可显式 set）。 */
    private ModelContextFactory modelContextFactory;

    public SessionKnowledgeQaService(EventManager eventManager,
            ConversationProperties cfg,
            ModelCatalogReader modelCatalog,
            KnowledgeEntryReadPort entryRead,
            KnowledgeBaseReadPort kbRead,
            ModelFactoryPort pipelineModelService,
            TenantConfigLookup tenantService,
            WebSearchProviderPort webSearchProviders,
            AgentResolver agentResolver) {
        this.resolution = new SessionQaResolution(modelCatalog, entryRead, kbRead);
        this.planAssembler = new QaExecutionPlanAssembler(cfg, modelCatalog, agentResolver,
                resolution, new QaWebSearchParams(tenantService, webSearchProviders), tenantService);
        this.runner = new QaPipelineRunner(eventManager,
                new SessionQaFallback(entryRead, pipelineModelService, () -> modelContextFactory));
        this.searchExecutor = new QaKnowledgeSearchExecutor(cfg, eventManager, modelCatalog,
                tenantService, resolution);
    }

    @Autowired(required = false)
    void setModelContextFactory(ModelContextFactory factory) {
        this.modelContextFactory = factory;
    }

    // ── seam 委托:实现随 Resolution 协作者(外部消费面不变) ──

    public static boolean isAgentMode(ObjectNode c) {
        return SessionQaResolution.isAgentMode(c);
    }

    public long resolveRetrievalTenantId(QaRequestAssembler.QaRequest req) {
        return resolution.resolveRetrievalTenantId(req);
    }

    public String resolveChatModelId(QaRequestAssembler.QaRequest req, List<String> knowledgeBaseIds,
            List<String> knowledgeIds) {
        return resolution.resolveChatModelId(req, knowledgeBaseIds, knowledgeIds);
    }

    public SessionQaResolution.MentionScope restrictMentionsToAgentScope(
            AgentLookup.AgentView agent, ObjectNode agentCfg,
            long sessionTenantId, List<String> kbIds, List<String> knowledgeIds) {
        return resolution.restrictMentionsToAgentScope(agent, agentCfg, sessionTenantId, kbIds, knowledgeIds);
    }

    public KnowledgeResolution resolveKnowledgeBases(QaRequestAssembler.QaRequest req) {
        return resolution.resolveKnowledgeBases(req);
    }

    public List<SearchTargetView> buildSearchTargets(long tenantId, List<String> knowledgeBaseIds,
            List<String> knowledgeIds, List<TagScope> tagScopes) {
        return resolution.buildSearchTargets(tenantId, knowledgeBaseIds, knowledgeIds, tagScopes);
    }

    public KnowledgeBaseRowView findKnowledgeBase(String kbId) {
        return resolution.findKnowledgeBase(kbId);
    }

    // KnowledgeQA 主流程（兼容门面：装配在 Assembler、执行在 Runner、请求级上下文属主在此）

    public void knowledgeQA(QaRequestAssembler.QaRequest req, EventBusInterface eventBus) {
        QaExecutionPlan plan = planAssembler.assemble(req, eventBus);

        // 进入 QA 事件处理前打上「按会话属主租户查」标记——管线内的会话/
        // 消息查询由此走**租户范围**（共享 agent 场景下当前主体不是属主，带 user 范围会查不到）。
        // 清理在请求收尾处（KnowledgeQaController 的 TenantContext.clear() 旁）。
        // qa.setup span 已在 Assembler 内先行 finish：它只描述请求装配段；
        // 会话查询作用域从事件处理入口开始才生效——标记/清理属主保持门面唯一。
        SessionLookupScope.mark();

        // 会话租户设定与 sessionId 传播由 TenantContext 承担；
        // 取消探针是线程级的：STOP 置 streamCtx.cancelled 后，各阶段循环能读到并退出
        CANCEL_PROBE.set(req.cancellationProbe);
        try {
            runner.run(plan.chatManage(), plan.events(), CANCEL_PROBE.get());
        } finally {
            CANCEL_PROBE.remove();
        }
        log.info("Knowledge base question answering initiated");
    }

    // KnowledgeQAByEvent（兼容门面：事件循环在 Runner；取消探针经显式参数传入 Runner）

    public void knowledgeQAByEvent(ChatManage chatManage, List<PipelineEventType> eventList) {
        runner.run(chatManage, eventList, CANCEL_PROBE.get());
    }

    // SearchKnowledge（兼容门面：搜索流在 QaKnowledgeSearchExecutor）

    public List<SearchResult> searchKnowledge(List<String> knowledgeBaseIds, List<String> knowledgeIds,
            List<TagScope> tagScopes, String query) {
        return searchExecutor.search(knowledgeBaseIds, knowledgeIds, tagScopes, query);
    }

    /** 当前执行线程的取消探针（来自 QaRequest；STOP 置位后返回非 null）。属主=本门面入口。 */
    private static final ThreadLocal<Supplier<String>> CANCEL_PROBE = new ThreadLocal<>();

    // 共享 QA helpers（签名保留，实现归位 QaScopeSupport）

    /** 判定骨架实现见 {@link QaScopeSupport#kbReadableByCaller}（保留签名：既有测试与协作者经此引用）。 */
    static boolean kbReadableByCaller(Long scopeTenantId, long ownerTenantId,
                                      java.util.function.BooleanSupplier sharedPermitsViewer) {
        return QaScopeSupport.kbReadableByCaller(scopeTenantId, ownerTenantId, sharedPermitsViewer);
    }

    /** 按 Unicode 码点截断：签名保留（潜在外部消费面），实现归位 {@link QaScopeSupport}。 */
    static String substringByCodePoints(String s, int max) {
        return QaScopeSupport.substringByCodePoints(s, max);
    }

    /** 当前语言（dev 缺省 en-US）。 */
    static String currentLanguage() {
        return "en-US";
    }

    // 纯函数族（签名保留，实现归位 QaScopeSupport）

    public static Map<String, List<String>> mergeTagScopesByKb(List<TagScope> scopes) {
        return QaScopeSupport.mergeTagScopesByKb(scopes);
    }

    public static List<String> uniqueNonEmptyStrings(List<String> values) {
        return QaScopeSupport.uniqueNonEmptyStrings(values);
    }

    public static List<String> intersectStrings(List<String> left, List<String> right) {
        return QaScopeSupport.intersectStrings(left, right);
    }

    /** 是否有知识检索范围：签名保留，实现归位 {@link QaScopeSupport}。 */
    public static boolean hasKnowledgeRetrievalScope(List<SearchTargetView> targets,
            List<String> kbIds, List<String> knowledgeIds) {
        return QaScopeSupport.hasKnowledgeRetrievalScope(targets, kbIds, knowledgeIds);
    }

    // 轻量视图

    /** resolveKnowledgeBases 的二元返回。 */
    public record KnowledgeResolution(List<String> kbIds, List<String> knowledgeIds) {}

    /** SearchTarget 的 service 面视图（管线面经 toPipeline 转换）。 */
    public static final class SearchTargetView {
        public String type = "";
        public String knowledgeBaseId = "";
        public long tenantId;
        public List<String> knowledgeIds = new ArrayList<>();
        public List<String> tagIds = new ArrayList<>();
        public List<String> scopeTagIds = new ArrayList<>();
        public boolean disableRecallThresholds;

        public List<SearchTarget> toPipeline() {
            return toPipelineList();
        }

        public List<SearchTarget> toPipelineList() {
            List<SearchTarget> out = new ArrayList<>();
            out.add(asPipelineTarget());
            return out;
        }

        public SearchTarget asPipelineTarget() {
            return new SearchTarget(type, knowledgeBaseId, tenantId,
                    knowledgeIds, tagIds, scopeTagIds, disableRecallThresholds);
        }

        public static List<SearchTarget> toPipeline(List<SearchTargetView> views) {
            List<SearchTarget> out = new ArrayList<>();
            if (views == null) {
                return out;
            }
            for (SearchTargetView v : views) {
                out.add(v.asPipelineTarget());
            }
            return out;
        }
    }
}
