package com.ragagent.retrieval.engine;

import com.ragagent.retrieval.api.VectorEngineTypes;
import com.ragagent.retrieval.api.VectorStoreEngineDescriptor;
import com.ragagent.retrieval.api.VectorStoreFieldDescriptor;
import java.util.List;

/**
 * 三种启用引擎的控制面描述目录——显示名、连接字段与索引字段的**唯一权威来源**。
 *
 * <p>顺序固定为 postgres、elasticsearch、milvus，`/vector-stores/types` 原样沿用。
 * 停用引擎不在此列：它们不注册、不进下拉、不参与控制面。</p>
 */
public final class EngineDescriptorCatalog {

    private EngineDescriptorCatalog() {
    }

    private static final List<VectorStoreEngineDescriptor> DESCRIPTORS = List.of(
            postgres(), elasticsearch(), milvus());

    public static List<VectorStoreEngineDescriptor> all() {
        return DESCRIPTORS;
    }

    /** 未启用类型返回 null（控制面按 unsupported 处理）。 */
    public static VectorStoreEngineDescriptor find(String engineType) {
        for (VectorStoreEngineDescriptor descriptor : DESCRIPTORS) {
            if (descriptor.type().equals(engineType)) {
                return descriptor;
            }
        }
        return null;
    }

    // ── postgres（pgvector + PGroonga） ─────────────────────────────────────

    private static VectorStoreEngineDescriptor postgres() {
        return new VectorStoreEngineDescriptor(VectorEngineTypes.POSTGRES, "PostgreSQL",
                List.of(
                        field("use_default_connection", "boolean", true, false,
                                "Use the default PostgreSQL connection", Boolean.TRUE),
                        field("addr", "string", false, false,
                                "Address (only when not using the default connection)", null),
                        field("username", "string", false, false, "Username", null),
                        secret("password", "Password")),
                List.of());
    }

    // ── elasticsearch ───────────────────────────────────────────────────────

    private static VectorStoreEngineDescriptor elasticsearch() {
        return new VectorStoreEngineDescriptor(VectorEngineTypes.ELASTICSEARCH, "Elasticsearch",
                List.of(
                        field("addr", "string", true, false, "URL", "http://localhost:9200"),
                        field("username", "string", false, false, "Username", "elastic"),
                        secret("password", "Password")),
                List.of(
                        field("indexName", "string", false, false, "Index Name", "ragagent"),
                        field("number_of_shards", "number", false, false, "Shards", 4),
                        field("number_of_replicas", "number", false, false, "Replicas", 1)));
    }

    // ── milvus ──────────────────────────────────────────────────────────────

    private static VectorStoreEngineDescriptor milvus() {
        return new VectorStoreEngineDescriptor(VectorEngineTypes.MILVUS, "Milvus",
                List.of(
                        field("addr", "string", true, false, "Address", "localhost:19530"),
                        field("database", "string", false, false, "Database Name", null),
                        field("username", "string", false, false, "Username", "root"),
                        secret("password", "Password")),
                List.of(
                        field("collectionName", "string", false, false, "Collection Name",
                                "ragagent_embeddings"),
                        field("shards_num", "number", false, false,
                                "Shards (write parallelism)", 1),
                        field("replica_number", "number", false, false,
                                "In-memory Replicas (read HA)", 1)));
    }

    // ── builders ────────────────────────────────────────────────────────────

    private static VectorStoreFieldDescriptor field(String name, String type, boolean required,
                                                    boolean sensitive, String description,
                                                    Object defaultValue) {
        return new VectorStoreFieldDescriptor(name, type, required, sensitive, defaultValue,
                description, false, null, null, null);
    }

    private static VectorStoreFieldDescriptor secret(String name, String description) {
        return new VectorStoreFieldDescriptor(name, "string", false, true, null,
                description, false, null, null, null);
    }
}
