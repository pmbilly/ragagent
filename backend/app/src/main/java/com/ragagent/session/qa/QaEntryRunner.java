package com.ragagent.session.qa;

import com.ragagent.channel.api.CreateKnowledgeQARequest;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantConfigLookup.TenantStorageView;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.SseSink;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.qa.QaRequestAssembler.QaMode;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.qa.agent.AgentResolver;
import com.ragagent.session.qa.budget.TokenBudgetService;
import com.ragagent.session.qa.knowledge.SessionQaResolution;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * QA 三入口中两个 SSE 入口（knowledge-chat / agent-chat）的**非 HTTP 入口**：
 * 绑定 → 解析（含共享/自有 agent 解析与读者租户）→ 执行循环，写面收敛到 {@link SseSink}。
 *
 * <p>HTTP 端点（{@code KnowledgeQaController}）与 embed 委托面
 * （{@code session.api.EmbedSessionAdapter}）共用本类，两个面语义恒一致；
 * embed 面 → 用例层 → 存储单向依赖，不允许 api → controller 反向回调。</p>
 *
 * <p>解析簇/执行簇（{@link QaRequestParser}/{@link QaTurnExecutor} 等）为本类协作者，
 * 由容器装配为单例——并发守卫（409）与 stop watcher 依赖单实例图。</p>
 */
@Component
public final class QaEntryRunner {

    private final QaRequestParser qaRequestParser;
    private final QaTurnExecutor executor;
    private final AgentResolver agentResolver;
    private final TenantConfigLookup tenantService;
    private final TokenBudgetService tokenBudget;

    public QaEntryRunner(QaRequestParser qaRequestParser, QaTurnExecutor executor,
            AgentResolver agentResolver,
            ObjectProvider<TenantConfigLookup> tenantServiceProvider,
            TokenBudgetService tokenBudget) {
        this.qaRequestParser = qaRequestParser;
        this.executor = executor;
        this.agentResolver = agentResolver;
        this.tenantService = tenantServiceProvider.getIfAvailable();
        this.tokenBudget = tokenBudget;
    }

    /** knowledge-chat 入口：绑定 → 解析 → NORMAL 模式执行。 */

    /** 预备态：bind/parse/模式判定完成（在请求线程同步完成，校验错误以 BizException 400/404 落 JSON）。 */
    public record PreparedQa(QaRequestContext reqCtx, QaMode mode, boolean generateTitle) {
    }

    /** knowledge-chat 的同步预备段（校验在调用线程）。 */
    /** 已绑定的请求版本（HTTP 控制器与 embed 委托同走这条）。 */
    public PreparedQa prepareKnowledgeQA(String rawSessionId, CreateKnowledgeQARequest request,
            String resourceUrls) {
        QaRequestBinder.requireQuery(request);
        ParsedRequest parsed = qaRequestParser.parseQARequest(rawSessionId, request, resourceUrls, "KnowledgeQA", agentResolver, currentTenant());
        tokenBudget.checkInteractive(currentTenantId(), parsed.reqCtx().query,
                TokenBudgetService.DEFAULT_COMPLETION_ALLOWANCE);
        return new PreparedQa(parsed.reqCtx(), QaMode.NORMAL, !request.disableTitle);
    }

    /** agent-chat 的同步预备段（含 agent 模式判定）。 */
    /** 已绑定的请求版本（HTTP 控制器与 embed 委托同走这条）。 */
    public PreparedQa prepareAgentQA(String rawSessionId, CreateKnowledgeQARequest request,
            String resourceUrls) {
        QaRequestBinder.requireQuery(request);
        ParsedRequest parsed = qaRequestParser.parseQARequest(rawSessionId, request, resourceUrls, "AgentQA", agentResolver, currentTenant());
        QaRequestContext reqCtx = parsed.reqCtx();
        tokenBudget.checkInteractive(currentTenantId(), reqCtx.query,
                TokenBudgetService.DEFAULT_COMPLETION_ALLOWANCE);

        // agent 模式判定：customAgent.agent_mode > request.agent_enabled
        boolean agentModeEnabled = request.agentEnabled;
        if (reqCtx.agentConfig != null) {
            agentModeEnabled = SessionQaResolution.isAgentMode(reqCtx.agentConfig);
        }
        if (agentModeEnabled && reqCtx.agentConfig == null) {
            throw BizException.of(SessionCode.QA_AGENT_ID_REQUIRED, 400);
        }
        if (agentModeEnabled) {
            return new PreparedQa(reqCtx, QaMode.AGENT, true);
        }
        return new PreparedQa(reqCtx, QaMode.NORMAL, !request.disableTitle);
    }

    /** 执行预备好的 QA（可在虚拟线程上运行；流泵与收尾归 {@code TurnStreamPump} 链）。 */
    public void runPrepared(PreparedQa prepared, SseSink sink) throws IOException {
        executor.executeQA(prepared.reqCtx(), prepared.mode(), prepared.generateTitle(), sink);
    }




    /**
     * 读者租户实体——供 Rewriter 解析"引用不带 provider scheme 时的租户默认
     * provider"。取不到租户实体时引用一律保留成 handle（降级形态）；
     * 按 TenantContext 的 id 取实体，与 {@code SystemController} /
     * {@code HybridSearchPort} 同一写法。
     */
    private static long currentTenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null || tid <= 0 ? 0L : tid;
    }

    private TenantStorageView currentTenant() {
        Long tid = TenantContext.currentTenantId();
        try {
            return tid == null || tid <= 0 || tenantService == null
                    ? null : tenantService.storageView(tid);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
