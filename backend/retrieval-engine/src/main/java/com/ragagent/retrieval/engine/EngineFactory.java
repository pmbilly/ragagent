package com.ragagent.retrieval.engine;

import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.api.VectorStoreView;
import com.ragagent.retrieval.engine.elasticsearch.ElasticsearchV8RetrieveRepository;
import com.ragagent.retrieval.engine.milvus.MilvusRetrieveRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 检索引擎工厂——从 {@link VectorStoreView} 配置按引擎类型构建检索引擎服务，
 * 并承担运行时地址的 SSRF 校验。
 *
 * <p><b>只登记三种启用引擎</b>：elasticsearch、postgres、milvus。其余类型在
 * {@link #findSpec(String)} 返回 null，构造时抛 {@link EngineNotSupportedException}，
 * 由注册表折算成 {@code ENGINE_TYPE_UNSUPPORTED}。</p>
 *
 * <p><b>构造与地址策略在同一张注册表登记</b>（{@link EngineSpec}）：新增引擎时两者不可能
 * 分开漏改。地址字段为空且未声明免检的注册项会在类初始化时直接失败（fail-closed）。</p>
 *
 * <h2>各引擎落地形态</h2>
 * <ul>
 *   <li>**elasticsearch**：v8 驱动（v7 不支持），建 driver → 包成
 *       {@link KeywordsVectorHybridRetrieveEngineService}</li>
 *   <li>**postgres**：运行时实例由 app 装配以默认连接上的既有 JDBC 件承担
 *       （{@code PgVectorEngineRepository}）；本工厂只保留控制面规则与免检声明，
 *       直接调用即抛明确指引</li>
 *   <li>**milvus**：REST v2 自持（{@code /v2/vectordb/…}；addr 缺省
 *       {@code localhost:19530}）</li>
 * </ul>
 *
 * <h2>地址策略</h2>
 * <ul>
 *   <li>postgres 免检（声明 {@code addressExempt}）；elasticsearch/milvus 检 {@code addr}；
 *       未登记的类型报 {@code vector store engine "<t>" has no SSRF address policy}；
 *       空地址放行；非空地址过 SSRF 校验，失败文案
 *       {@code <label> failed SSRF validation: <err>}</li>
 *   <li>索引配置取值：shards 缺省 <b>0</b>、replicas 缺省 <b>-1</b>——
 *       0/-1 视为"未设置"，由各驱动按内部缺省落地</li>
 * </ul>
 */
public final class EngineFactory {

    private EngineFactory() {
    }

    /** 建不起来时的失败（调用方可据类型分类）。 */
    public static class EngineNotSupportedException extends RuntimeException {
        public EngineNotSupportedException(String message) {
            super(message);
        }
    }

    /** 构造一条引擎服务。 */
    @FunctionalInterface
    interface EngineBuilder {
        KeywordsVectorHybridRetrieveEngineService build(VectorStoreView store, SsrfGuard guard);
    }

    /** 地址策略的一条：{@code label} 逐字进错误文案；取值返回空串＝未配置（放行）。 */
    public record AddressField(String label, Function<ConnectionConfig, String> value) {
    }

    /** 控制面必填规则：{@code satisfied} 为 false 时抛 {@code message}。 */
    public record RequiredField(String field, String engine, Predicate<ConnectionConfig> satisfied) {
    }

    /**
     * 引擎注册项：构造 + 运行时地址策略 + 控制面必填/地址规则。
     *
     * <p>运行时地址字段必须显式二选一——声明字段，或 {@code addressExempt}
     * （无远端地址 / 不走本工厂）。空字段 + 非免检＝登记错误，类初始化即失败。
     * 控制面规则可以为空，未知引擎由 {@link #findSpec(String)} 返回 null。</p>
     */
    public record EngineSpec(EngineBuilder builder, List<AddressField> runtimeAddressFields,
                      List<AddressField> controlAddressFields, List<RequiredField> requiredFields,
                      boolean addressExempt) {

        public EngineSpec {
            if (runtimeAddressFields.isEmpty() && !addressExempt) {
                throw new IllegalArgumentException(
                        "engine spec needs address fields or addressExempt");
            }
        }
    }

    private static final Map<String, EngineSpec> SPECS = Map.ofEntries(
            Map.entry(EngineTypes.ENGINE_ELASTICSEARCH, new EngineSpec(
                    EngineFactory::elasticsearch,
                    List.of(addrField()), List.of(addrField()),
                    List.of(required("addr", "elasticsearch", c -> filled(c.addr))),
                    false)),
            Map.entry(EngineTypes.ENGINE_POSTGRES, new EngineSpec(
                    EngineFactory::postgresUnsupported, List.of(), List.of(),
                    List.of(required("addr or use_default_connection", "postgres",
                            c -> c.useDefaultConnection || filled(c.addr))),
                    true)),
            Map.entry(EngineTypes.ENGINE_MILVUS, new EngineSpec(
                    EngineFactory::milvus,
                    List.of(addrField()), List.of(addrField()),
                    List.of(required("addr", "milvus", c -> filled(c.addr))),
                    false)));

    /**
     * 先做地址策略校验，再按引擎类型建服务。
     * {@code guard} 为空 = 测试口（跳过地址校验）。
     */
    public static KeywordsVectorHybridRetrieveEngineService createFromStore(VectorStoreView store,
                                                                            SsrfGuard guard) {
        EngineSpec spec = specFor(store.getEngineType());
        validate(spec, connectionConfig(store), guard);
        return spec.builder().build(store, guard);
    }

    /** 逐引擎的地址策略 + SSRF 校验。 */
    static void validateRuntimeVectorStoreAddresses(VectorStoreView store, SsrfGuard guard) {
        validate(specFor(store.getEngineType()), connectionConfig(store), guard);
    }

    /** 未登记引擎返回 null（控制面据此决定放行或 fail-closed）。 */
    public static EngineSpec findSpec(String engineType) {
        return SPECS.get(engineType == null ? "" : engineType);
    }

    private static EngineSpec specFor(String engineType) {
        String type = engineType == null ? "" : engineType;
        EngineSpec spec = findSpec(type);
        if (spec == null) {
            throw new EngineNotSupportedException("vector store engine \"" + type
                    + "\" has no SSRF address policy");
        }
        return spec;
    }

    private static void validate(EngineSpec spec, ConnectionConfig cc, SsrfGuard guard) {
        for (AddressField field : spec.runtimeAddressFields()) {
            check(field.label(), field.value().apply(cc), guard);
        }
    }

    private static ConnectionConfig connectionConfig(VectorStoreView store) {
        return store.getConnectionConfig() == null ? new ConnectionConfig()
                : store.getConnectionConfig();
    }

    // ── 地址字段 ────────────────────────────────────────────────────────────

    private static AddressField addrField() {
        return new AddressField("vector store address", cc -> cc.addr);
    }

    private static RequiredField required(String field, String engine,
                                          Predicate<ConnectionConfig> satisfied) {
        return new RequiredField(field, engine, satisfied);
    }

    private static boolean filled(String value) {
        return value != null && !value.isEmpty();
    }

    // ── 逐引擎构造 ──────────────────────────────────────────────────────────

    private static KeywordsVectorHybridRetrieveEngineService elasticsearch(
            VectorStoreView store, SsrfGuard guard) {
        // 与其余分支同款判空：connection_config 为 NULL 的 DB-store 行
        // （type handler 可能给 null）在启动/重建期会 NPE
        ConnectionConfig cc = connectionConfig(store);
        IndexConfig idx = store.getIndexConfig();
        String indexName = idx == null ? "" : idx.indexName;
        int shards = idx != null && idx.numberOfShards > 0 ? idx.numberOfShards : 0;
        int replicas = idx != null && idx.numberOfReplicas > 0 ? idx.numberOfReplicas : -1;
        ElasticsearchV8RetrieveRepository repo = new ElasticsearchV8RetrieveRepository(
                cc.addr, indexName, shards, replicas, cc.username, cc.password, guard);
        return new KeywordsVectorHybridRetrieveEngineService(repo,
                EngineTypes.ENGINE_ELASTICSEARCH);
    }

    private static KeywordsVectorHybridRetrieveEngineService postgresUnsupported(
            VectorStoreView store, SsrfGuard guard) {
        // postgres 的读/写由默认连接上的既有 JDBC 件承担；app 装配直接复用
        // PgVectorEngineRepository，不经本工厂（见 RetrievalEngineWiringConfig）。
        throw new EngineNotSupportedException(
                "postgres retriever is served by the existing JDBC pieces"
                + " (PgVectorRetrieveRepository / VectorStoreService), not by this"
                + " factory");
    }

    private static KeywordsVectorHybridRetrieveEngineService milvus(
            VectorStoreView store, SsrfGuard guard) {
        // addr 缺省 localhost:19530；username/password/
        // database 非空才设；本实现走 REST v2（见驱动类注释）。
        ConnectionConfig cc = connectionConfig(store);
        String milvusAddr = cc.addr == null || cc.addr.isEmpty()
                ? "localhost:19530" : cc.addr;
        MilvusRetrieveRepository repo = MilvusRetrieveRepository.create(milvusAddr,
                cc.username, cc.password, cc.database,
                store.getIndexConfig(), guard);
        return new KeywordsVectorHybridRetrieveEngineService(repo,
                EngineTypes.ENGINE_MILVUS);
    }

    private static void check(String label, String endpoint, SsrfGuard guard) {
        String value = endpoint == null ? "" : endpoint.trim();
        if (value.isEmpty()) {
            return;
        }
        if (guard == null) {
            return;
        }
        try {
            guard.validateURLForSSRF(value);
        } catch (RuntimeException e) {
            throw new EngineNotSupportedException(
                    label + " failed SSRF validation: " + e.getMessage());
        }
    }

}
