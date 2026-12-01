package com.ragagent.config;



import com.ragagent.framework.config.RetrievalDriverProperties;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.retrieval.api.TenantStoreOwnership;
import com.ragagent.retrieval.api.VectorStoreView;
import com.ragagent.retrieval.config.RetrievalEnvLookup;
import com.ragagent.retrieval.engine.EngineFactory;
import com.ragagent.retrieval.engine.EngineRegistry;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.KeywordsVectorHybridRetrieveEngineService;
import com.ragagent.retrieval.engine.RetrieveEngineService;
import com.ragagent.retrieval.engine.VectorStoreRepoOwnership;
import com.ragagent.retrieval.engine.VectorStoreService;
import com.ragagent.retrieval.engine.elasticsearch.ElasticsearchV8RetrieveRepository;
import com.ragagent.retrieval.engine.milvus.MilvusRetrieveRepository;
import com.ragagent.retrieval.engine.pgvector.PgVectorEngineRepository;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import com.ragagent.retrieval.spi.VectorStoreCatalog;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 检索引擎层的生产装配。
 *
 * <h2>装配三件</h2>
 * <ul>
 *   <li>{@link EngineRegistry}：挂存储查找端口 + 引擎工厂（含 SSRF 地址策略），
 *       让 DB-store（vector_stores 表绑定）能按需重建；postgres 的 DB-store 实例
 *       复用默认连接上的 {@link PgVectorEngineRepository}，其余两种走
 *       {@link EngineFactory}。</li>
 *   <li><b>env-store 注册</b>：按 {@code RETRIEVE_DRIVER} 逐段注册进程级引擎——
 *       postgres 由 {@link PgVectorEngineRepository} 承担（既有 JDBC 件的引擎口适配）；
 *       elasticsearch 从 {@code ELASTICSEARCH_ADDR/USERNAME/PASSWORD} 现场建 v8 驱动；
 *       milvus 同法（{@code MILVUS_*}）。<b>只有这三种驱动可用</b>；
 *       停用/未知驱动在装配期直接失败并指出类型。</li>
 *   <li>{@link TenantStoreOwnership}：store 归属查表（工厂的跨租户防御）。</li>
 * </ul>
 *
 * <p>单个引擎的构造失败（如 ES 缺 addr）只记日志继续——注册表缺一个
 * env-store 时检索按"租户有效引擎里挑得到谁"运行，不阻塞启动。</p>
 */
@Configuration
public class RetrievalEngineWiringConfig {

    private static final Logger log = LoggerFactory.getLogger(RetrievalEngineWiringConfig.class);

    /**
     * 安装检索域环境查找面。
     *
     * <p>刻意的安装点：本域引擎在其 {@code @Bean} 方法里构造，而构造期就要读集合/索引名等
     * env 回落值——放在本类构造器里装，必然早于任何引擎 bean；放进通用快照装配类则
     * bean 实例化顺序不保证（会静默丢掉 env 里配的集合名）。</p>
     */
    public RetrievalEngineWiringConfig(Environment environment) {
        RetrievalEnvLookup.install(EnvPropertyLookup.of(environment));
    }

    @Bean
    public PgVectorEngineRepository pgVectorEngineRepository(PgVectorRetrieveRepository readRepo,
                                                             VectorStoreService writeSvc,
                                                             DataSource dataSource) {
        return new PgVectorEngineRepository(readRepo, writeSvc, dataSource);
    }

    @Bean
    public EngineRegistry retrievalEngineRegistry(VectorStoreCatalog storeLookup, SsrfGuard guard,
                                                  PgVectorEngineRepository pgAdapter,
                                                  RetrievalDriverProperties driverProperties) {
        EngineRegistry registry = new EngineRegistry(storeLookup, store ->
                storeEngine(store, pgAdapter, guard));
        // RETRIEVE_DRIVER 按逗号分段——逐段必须是启用引擎
        String driver = driverProperties.driver();
        String[] drivers = driver == null ? new String[] {""} : driver.split(",");
        registerEnvStores(registry, drivers, pgAdapter, guard);
        return registry;
    }

    /** DB-store 构造：postgres 复用默认连接适配器，其余两种走引擎工厂。 */
    private static RetrieveEngineService storeEngine(VectorStoreView store,
                                                     PgVectorEngineRepository pgAdapter,
                                                     SsrfGuard guard) {
        if (EngineTypes.ENGINE_POSTGRES.equals(store.getEngineType())) {
            return new KeywordsVectorHybridRetrieveEngineService(pgAdapter,
                    EngineTypes.ENGINE_POSTGRES);
        }
        return EngineFactory.createFromStore(store, guard);
    }

    /** env-store 注册主体（抽出便于测试：传定 drivers 而不读进程环境）。 */
    static void registerEnvStores(EngineRegistry registry, String[] drivers,
                                  PgVectorEngineRepository pgAdapter, SsrfGuard guard) {
        for (String d : drivers) {
            String driver = d == null ? "" : d.strip();
            switch (driver) {
                case "postgres":
                    register(registry, new KeywordsVectorHybridRetrieveEngineService(pgAdapter,
                            EngineTypes.ENGINE_POSTGRES), "postgres");
                    break;
                case "elasticsearch_v8", "elasticsearch":
                    envElasticsearch(registry);
                    break;
                case "milvus":
                    envMilvus(registry, guard);
                    break;
                case "":
                    break;
                default:
                    throw new IllegalStateException(
                            "unsupported retrieval engine type: " + driver
                            + " (enabled: postgres, elasticsearch, milvus)");
            }
        }
    }

    /**
     * env-path 的 Milvus 注册——{@code MILVUS_ADDRESS}
     * （缺省 {@code localhost:19530}）/ {@code MILVUS_USERNAME} / {@code MILVUS_PASSWORD} /
     * {@code MILVUS_DB_NAME}（均非空才设）。地址过 SSRF 校验（构造期一次）。
     */
    private static void envMilvus(EngineRegistry registry, SsrfGuard guard) {
        String label = "milvus";
        String addr = env("MILVUS_ADDRESS");
        if (addr.isEmpty()) {
            addr = "localhost:19530";
        }
        try {
            MilvusRetrieveRepository repo =
                    MilvusRetrieveRepository.create(addr,
                            env("MILVUS_USERNAME"), env("MILVUS_PASSWORD"), env("MILVUS_DB_NAME"),
                            null, guard);
            register(registry, new KeywordsVectorHybridRetrieveEngineService(repo,
                    EngineTypes.ENGINE_MILVUS), label);
        } catch (RuntimeException e) {
            log.error("Create {} client failed", label, e);
        }
    }

    @Bean
    public TenantStoreOwnership tenantStoreOwnership(VectorStoreCatalog storeLookup) {
        return new VectorStoreRepoOwnership(storeLookup);
    }

    private static void register(EngineRegistry registry, RetrieveEngineService service,
                                 String label) {
        try {
            registry.register(service);
        } catch (RuntimeException e) {
            log.error("Register {} retrieve engine failed", label, e);
            return;
        }
        log.info("Register {} retrieve engine success", label);
    }

    /**
     * env-path 的 ES 注册——客户端从 ELASTICSEARCH_* env 建，索引名/shards/replicas
     * 走缺省；地址是运维给的，不走 SSRF 组件（guard 传 null——SSRF 校验属 DB-store 工厂路径）。
     */
    private static void envElasticsearch(EngineRegistry registry) {
        String label = "elasticsearch";
        String addr = env("ELASTICSEARCH_ADDR");
        if (addr.isEmpty()) {
            log.error("Create {} client failed: ELASTICSEARCH_ADDR is required", label);
            return;
        }
        try {
            KeywordsVectorHybridRetrieveEngineService engine =
                    new KeywordsVectorHybridRetrieveEngineService(
                            new ElasticsearchV8RetrieveRepository(addr, "", 0, -1,
                                    env("ELASTICSEARCH_USERNAME"), env("ELASTICSEARCH_PASSWORD"), null),
                            EngineTypes.ENGINE_ELASTICSEARCH);
            register(registry, engine, label);
        } catch (RuntimeException e) {
            log.error("Create {} client failed", label, e);
        }
    }

    private static String env(String key) {
        String v = RetrievalEnvLookup.get(key);
        return v == null ? "" : v;
    }
}
