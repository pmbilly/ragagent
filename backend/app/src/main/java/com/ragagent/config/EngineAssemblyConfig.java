package com.ragagent.config;

import com.ragagent.agentengine.AgentEngineFactoryImpl;
import com.ragagent.agentengine.spi.McpToolProvider;
import com.ragagent.agentengine.spi.SkillCatalog;
import com.ragagent.agentmanagement.adapter.SkillCatalogAdapter;
import com.ragagent.agentmanagement.skill.SkillCatalogService;
import com.ragagent.framework.config.RetrievalDriverProperties;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.event.EventBusFactory;
import com.ragagent.framework.security.CryptoService;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.stream.StreamManagerConfig;
import com.ragagent.framework.stream.StreamProperties;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tracing.langfuse.LangfuseEnvProperties;
import com.ragagent.knowledge.adapter.KnowledgeSearchSourceAdapter;
import com.ragagent.knowledge.api.prompt.ExtractPrompts;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.modelruntime.api.EmbeddingPort;
import com.ragagent.modelruntime.api.ModelContextFactory;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.assembly.ModelRuntimeAssembler;
import com.ragagent.modelruntime.context.Registry;
import com.ragagent.modelruntime.embedding.ModelRuntimeEmbeddingAdapter;
import com.ragagent.modelruntime.extract.EntityExtractionAdapter;
import com.ragagent.modelruntime.limiter.ConcurrencyGovernor;
import com.ragagent.modelruntime.ollama.OllamaService;
import com.ragagent.modelruntime.provider.ProviderModelConfigValidator;
import com.ragagent.modelruntime.provider.asr.AsrTranscriberRouter;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.modelruntime.spi.ModelFactsReader;
import com.ragagent.modelruntime.tracing.LangfuseWiring;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import com.ragagent.retrieval.api.TenantStoreOwnership;
import com.ragagent.retrieval.engine.IndexEngineGateway;
import com.ragagent.retrieval.engine.RetrieveEngineRegistry;
import com.ragagent.retrieval.engine.VectorStoreEngineCatalog;
import com.ragagent.retrieval.engine.VectorStoreService;
import com.ragagent.retrieval.engine.pgvector.PgVectorEngineRepository;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import com.ragagent.retrieval.graph.Neo4jGraphConfig;
import com.ragagent.retrieval.graph.Neo4jProperties;
import com.ragagent.retrieval.hybrid.HybridSearchService;
import com.ragagent.retrieval.spi.KnowledgeBaseTenantResolver;
import com.ragagent.retrieval.spi.KnowledgeSearchSource;
import com.ragagent.retrieval.spi.TenantRetrievalSettings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 三个引擎模块的**唯一装配点**：显式创建公开 API Bean、显式注入 app 侧 SPI 实现。
 *
 * <p>引擎实现由本类显式装配，不用 {@code @Component}/{@code @Service}/{@code @Configuration} 自注册；
 * 业务代码只经 {@code api}/{@code spi} 取 Bean，不按内部实现类型查找。</p>
 */
@Configuration
public class EngineAssemblyConfig {

    // ── model-runtime ──────────────────────────────────────────────────────

    @Bean
    public ConcurrencyGovernor modelConcurrencyGovernor() {
        return new ConcurrencyGovernor();
    }

    @Bean
    public ProviderModelConfigValidator providerModelConfigValidator() {
        return new ProviderModelConfigValidator();
    }

    @Bean
    public AsrTranscriberRouter asrTranscriberRouter(SsrfGuard ssrfGuard) {
        return new AsrTranscriberRouter(ssrfGuard);
    }

    @Bean
    public EntityExtractionAdapter entityExtractionAdapter() {
        return new EntityExtractionAdapter();
    }

    @Bean
    public LangfuseWiring langfuseWiring(
            LangfuseEnvProperties properties) {
        return new LangfuseWiring(properties);
    }

    @Bean
    public StreamManager streamManager(StreamProperties properties,
            ObjectProvider<StringRedisTemplate> templates) {
        return StreamManagerConfig.create(properties, templates);
    }

    @Bean
    public ModelRuntime modelRuntime(ModelCatalogReader modelCatalog,
            CryptoService cryptoService, ObjectProvider<OllamaService> ollamaService,
            ConcurrencyGovernor governor, SsrfGuard ssrfGuard) {
        return new ModelRuntimeAssembler(modelCatalog, cryptoService, ollamaService, governor,
                ssrfGuard);
    }

    @Bean
    public EmbeddingPort embeddingPort(ModelRuntime modelRuntime) {
        return new ModelRuntimeEmbeddingAdapter(modelRuntime);
    }

    @Bean
    public OllamaService ollamaService() {
        return OllamaService.getOllamaService();
    }

    @Bean
    public ExtractPrompts extractPrompts() {
        return new ExtractPrompts();
    }

    // ── retrieval-engine ───────────────────────────────────────────────────

    @Bean
    public PgVectorRetrieveRepository pgVectorRetrieveRepository(JdbcTemplate jdbc,
            PlatformTransactionManager txManager) {
        return new PgVectorRetrieveRepository(jdbc, txManager);
    }

    @Bean
    public VectorStoreService vectorStoreService(JdbcTemplate jdbc,
            KnowledgeBaseTenantResolver tenantResolver) {
        return new VectorStoreService(jdbc, tenantResolver);
    }

    @Bean
    public VectorStoreEngineCatalog vectorStoreEngineCatalog(SsrfGuard ssrfGuard) {
        return new VectorStoreEngineCatalog(ssrfGuard);
    }

    @Bean
    public IndexEngineGateway indexEngineGateway(RetrieveEngineRegistry registry,
            TenantStoreOwnership ownership, PgVectorEngineRepository pgAdapter) {
        return new IndexEngineGateway(registry, ownership, pgAdapter);
    }

    @Bean
    public HybridSearchService hybridSearchService(KnowledgeSearchSource knowledgeSource,
            ModelFactsReader modelFacts, TenantRetrievalSettings tenantSettings,
            EmbeddingPort embeddingPort, RetrieveEngineRegistry registry,
            TenantStoreOwnership ownership, RetrievalDriverProperties driverProperties) {
        return new HybridSearchService(knowledgeSource, modelFacts, tenantSettings, embeddingPort,
                registry, ownership, driverProperties);
    }

    @Bean
    public KnowledgeSearchSource knowledgeSearchSource(
            ObjectProvider<KnowledgeBaseQueryService> kb,
            ObjectProvider<DocumentQueryService> docs,
            ObjectProvider<ChunkRepository> chunks) {
        return new KnowledgeSearchSourceAdapter(kb.getObject(), docs.getObject(), chunks.getObject());
    }

    @Bean
    public TenantRetrievalSettings tenantRetrievalSettings(
            ObjectProvider<TenantConfigLookup> lookup) {
        return new RetrievalTenantSettingsAdapter(lookup.getObject());
    }

    @Bean
    public RetrieveGraphRepository retrieveGraphRepository(Neo4jProperties properties) {
        return Neo4jGraphConfig.createRepository(properties);
    }

    // ── agent-engine ───────────────────────────────────────────────────────

    @Bean
    public AgentEngineFactoryImpl agentEngineFactory(SkillCatalog skillCatalog,
            McpToolProvider mcpTools, EventBusFactory eventBusFactory,
            ObjectProvider<ErrorMessageRenderer> errorRenderer,
            ModelContextFactory modelContextFactory) {
        return new AgentEngineFactoryImpl(skillCatalog, mcpTools, eventBusFactory,
                errorRenderer, modelContextFactory);
    }

    @Bean
    public SkillCatalog skillCatalog(SkillCatalogService service) {
        return new SkillCatalogAdapter(service);
    }

    @Bean
    public ModelContextFactory modelContextFactory() {
        return Registry::new;
    }
}
