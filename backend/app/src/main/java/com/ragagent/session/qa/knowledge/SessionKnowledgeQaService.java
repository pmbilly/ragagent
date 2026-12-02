package com.ragagent.session.qa.knowledge;

import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.qa.QaRequestAssembler;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.PipelineEventType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 知识问答 service 面（chat_pipeline 的调用方）。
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
 * <p>门面只保留三条入口签名、请求级上下文属主
 * （{@code SessionLookupScope} 标记 + 取消探针 ThreadLocal + 清理时机）与数据形状
 * （{@code KnowledgeResolution}/{@code SearchTargetView}）。</p>
 */
@Service
public class SessionKnowledgeQaService {

    private static final Logger log = LoggerFactory.getLogger(SessionKnowledgeQaService.class);

    /** 解析协作者（保留在门面装配面；调用方直接依赖其真实属主）。 */
    final SessionQaResolution resolution;
    /** 执行计划装配（拥有 qa.setup span 生命周期）。 */
    final QaExecutionPlanAssembler planAssembler;
    /** Pipeline 事件执行。 */
    final QaPipelineRunner runner;
    /** 无 LLM 搜索流执行。 */
    final QaKnowledgeSearchExecutor searchExecutor;

    public SessionKnowledgeQaService(SessionQaResolution resolution,
            QaExecutionPlanAssembler planAssembler,
            QaPipelineRunner runner,
            QaKnowledgeSearchExecutor searchExecutor) {
        this.resolution = resolution;
        this.planAssembler = planAssembler;
        this.runner = runner;
        this.searchExecutor = searchExecutor;
    }

    // KnowledgeQA 主流程（装配在 Assembler、执行在 Runner、请求级上下文属主在此）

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

    // KnowledgeQAByEvent（事件循环在 Runner；取消探针经显式参数传入 Runner）

    public void knowledgeQAByEvent(ChatManage chatManage, List<PipelineEventType> eventList) {
        runner.run(chatManage, eventList, CANCEL_PROBE.get());
    }

    // SearchKnowledge（搜索流在 QaKnowledgeSearchExecutor）

    public List<SearchResult> searchKnowledge(List<String> knowledgeBaseIds, List<String> knowledgeIds,
            List<QaRequestAssembler.TagScope> tagScopes, String query) {
        return searchExecutor.search(knowledgeBaseIds, knowledgeIds, tagScopes, query);
    }

    /** 当前执行线程的取消探针（来自 QaRequest；STOP 置位后返回非 null）。属主=本门面入口。 */
    private static final ThreadLocal<Supplier<String>> CANCEL_PROBE = new ThreadLocal<>();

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
