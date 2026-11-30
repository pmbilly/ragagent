package com.ragagent.retrieval.api;

import java.util.Set;

/**
 * 向量 / 检索引擎类型的**唯一常量来源**。
 *
 * <p>运行集合只有三种：{@link #POSTGRES}、{@link #ELASTICSEARCH}、{@link #MILVUS}。
 * {@link #ALL} 与 {@link #CONFIGURABLE} 都精确等于这三种——三种引擎既可作为环境引擎
 * （{@code RETRIEVE_DRIVER}）出现，也可作为数据库里的 {@code vector_stores} 行注册。</p>
 *
 * <p>其余六个常量（sqlite/opensearch/doris/qdrant/weaviate/tencent_vectordb）只为停用
 * 引擎的 main 源码编译保留：不注册 Bean、不进 env 探测、不出现在类型接口中。</p>
 */
public final class VectorEngineTypes {

    private VectorEngineTypes() {
    }

    public static final String ELASTICSEARCH = "elasticsearch";
    public static final String POSTGRES = "postgres";
    public static final String MILVUS = "milvus";

    // ── 停用引擎：只保留常量供 main 源码编译，运行集合不含它们 ──────────────
    /** 停用引擎，仅源码编译保留。 */
    public static final String SQLITE = "sqlite";
    /** 停用引擎，仅源码编译保留。 */
    public static final String OPENSEARCH = "opensearch";
    /** 停用引擎，仅源码编译保留。 */
    public static final String DORIS = "doris";
    /** 停用引擎，仅源码编译保留。 */
    public static final String QDRANT = "qdrant";
    /** 停用引擎，仅源码编译保留。 */
    public static final String WEAVIATE = "weaviate";
    /** 停用引擎，仅源码编译保留。 */
    public static final String TENCENT_VECTORDB = "tencent_vectordb";

    /** 全部可运行引擎类型。 */
    public static final Set<String> ALL = Set.of(POSTGRES, ELASTICSEARCH, MILVUS);

    /** 可注册为 DB 向量库的类型（与运行集合一致）。 */
    public static final Set<String> CONFIGURABLE = Set.of(POSTGRES, ELASTICSEARCH, MILVUS);
}
