package com.ragagent.session.qa.knowledge;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.ModelContextTestSupport;
import com.ragagent.session.qa.agent.AgentResolver;
import com.ragagent.session.rag.EventManager;
import com.ragagent.websearch.api.WebSearchProviderPort;

/** 问答门面的测试装配：协作者 → 门面四参构造（与组合根 bean 图等价）。 */
final class QaServiceFixture {

    private QaServiceFixture() {
    }

    static SessionKnowledgeQaService service(EventManager eventManager,
            ConversationProperties cfg,
            ModelCatalogReader modelCatalog,
            KnowledgeEntryReadPort entryRead,
            KnowledgeBaseReadPort kbRead,
            ModelFactoryPort pipelineModelService,
            TenantConfigLookup tenantService,
            WebSearchProviderPort webSearchProviders,
            AgentResolver agentResolver) {
        SessionQaResolution resolution = new SessionQaResolution(modelCatalog, entryRead, kbRead);
        QaWebSearchParams webSearchParams = new QaWebSearchParams(tenantService, webSearchProviders);
        QaExecutionPlanAssembler planAssembler = new QaExecutionPlanAssembler(cfg, modelCatalog,
                agentResolver, resolution, webSearchParams, tenantService);
        SessionQaFallback fallback = new SessionQaFallback(entryRead, pipelineModelService,
                ModelContextTestSupport::factory);
        QaPipelineRunner runner = new QaPipelineRunner(eventManager, fallback);
        QaKnowledgeSearchExecutor searchExecutor = new QaKnowledgeSearchExecutor(cfg, eventManager,
                modelCatalog, tenantService, resolution);
        return new SessionKnowledgeQaService(resolution, planAssembler, runner, searchExecutor);
    }
}
