package com.ragagent.retrieval.engine.milvus;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.retrieval.engine.milvus.MilvusRestClient.Json;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Milvus 集合管理：命名、按维度确保（带 memo 状态）、列举与前缀判定。
 *
 * <p>Search/Write 两个协议客户端共享<b>同一个实例</b>——ensure 的 per-dimension
 * memo 与 schema 构造只此一份，不得复制初始化状态。</p>
 */
final class MilvusCollections {

    private static final Logger log = LoggerFactory.getLogger(MilvusCollections.class);

    private final MilvusRestClient client;
    private final String collectionBaseName;
    private final String metricType;
    private final int shardsNum;
    private final int replicaNumber;

    private final ConcurrentHashMap<Integer, Boolean> initializedCollections =
            new ConcurrentHashMap<>();

    MilvusCollections(MilvusRestClient client, String collectionBaseName, String metricType,
                      int shardsNum, int replicaNumber) {
        this.client = client;
        this.collectionBaseName = collectionBaseName;
        this.metricType = metricType;
        this.shardsNum = shardsNum;
        this.replicaNumber = replicaNumber;
    }

    MilvusRestClient client() {
        return client;
    }

    String collectionName(int dimension) {
        return collectionBaseName + "_" + dimension;
    }

    void ensureCollection(int dimension) {
        if (initializedCollections.containsKey(dimension)) {
            return;
        }
        String name = collectionName(dimension);
        boolean has;
        try {
            has = client.hasCollection(name);
        } catch (RuntimeException e) {
            log.error("[Milvus] Failed to check collection existence", e);
            throw new IllegalStateException(
                    "failed to check collection existence: " + e.getMessage(), e);
        }
        if (!has) {
            log.info("[Milvus] Creating collection {} with dimension {}", name, dimension);
            try {
                client.createCollection(collectionBody(name, dimension));
            } catch (RuntimeException e) {
                log.error("[Milvus] Failed to create collection", e);
                throw new IllegalStateException(
                        "failed to create collection: " + e.getMessage(), e);
            }
            log.info("[Milvus] Successfully created collection {}", name);
        }
        try {
            client.loadCollection(name, replicaNumber);
        } catch (RuntimeException e) {
            log.error("[Milvus] Failed to load collection", e);
            throw new IllegalStateException("failed to load collection: " + e.getMessage(), e);
        }
        initializedCollections.put(dimension, true);
    }

    /** 集合体：schema（含 BM25 函数）+ indexParams（按字段写入序）。 */
    ObjectNode collectionBody(String name, int dimension) {
        ObjectNode body = Json.object();
        body.put("collectionName", name);
        if (shardsNum > 0) {
            body.put("shardsNum", shardsNum);
        }
        ObjectNode schema = body.putObject("schema");
        schema.put("autoID", false);
        schema.put("enableDynamicField", false);
        schema.put("description", "RagAgent embeddings collection with dimension " + dimension);
        ArrayNode fields = schema.putArray("fields");
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_ID, 1024, true));
        fields.add(floatVectorField(MilvusRetrieveRepository.FIELD_EMBEDDING, dimension));
        ObjectNode content = varcharField(MilvusRetrieveRepository.FIELD_CONTENT, 65535, false);
        // 保留 max_length，再补 analyzer/match 开关
        ObjectNode contentParams = (ObjectNode) content.path("elementTypeParams");
        contentParams.put("enable_analyzer", true);
        contentParams.put("enable_match", true);
        fields.add(content);
        ObjectNode sparse = Json.object();
        sparse.put("fieldName", MilvusRetrieveRepository.FIELD_CONTENT_SPARSE);
        sparse.put("dataType", "SparseFloatVector");
        fields.add(sparse);
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_SOURCE_ID, 255, false));
        ObjectNode sourceType = Json.object();
        sourceType.put("fieldName", MilvusRetrieveRepository.FIELD_SOURCE_TYPE);
        sourceType.put("dataType", "Int64");
        fields.add(sourceType);
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_CHUNK_ID, 255, false));
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_KNOWLEDGE_ID, 255, false));
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_KNOWLEDGE_BASE_ID, 255, false));
        fields.add(varcharField(MilvusRetrieveRepository.FIELD_TAG_ID, 255, false));
        ObjectNode enabled = Json.object();
        enabled.put("fieldName", MilvusRetrieveRepository.FIELD_IS_ENABLED);
        enabled.put("dataType", "Bool");
        fields.add(enabled);

        ArrayNode functions = schema.putArray("functions");
        ObjectNode bm25 = functions.addObject();
        bm25.put("name", "text_bm25_emb");
        bm25.put("type", "BM25");
        bm25.putArray("inputFieldNames").add(MilvusRetrieveRepository.FIELD_CONTENT);
        bm25.putArray("outputFieldNames").add(MilvusRetrieveRepository.FIELD_CONTENT_SPARSE);

        ArrayNode indexParams = body.putArray("indexParams");
        ObjectNode embeddingIndex = indexParams.addObject();
        embeddingIndex.put("fieldName", MilvusRetrieveRepository.FIELD_EMBEDDING);
        embeddingIndex.put("indexName", MilvusRetrieveRepository.FIELD_EMBEDDING);
        embeddingIndex.put("metricType", metricType);
        embeddingIndex.put("indexType", "HNSW");
        ObjectNode params = embeddingIndex.putObject("params");
        params.put("M", MilvusRetrieveRepository.HNSW_M);
        params.put("efConstruction", MilvusRetrieveRepository.HNSW_EF_CONSTRUCTION);
        ObjectNode sparseIndex = indexParams.addObject();
        sparseIndex.put("fieldName", MilvusRetrieveRepository.FIELD_CONTENT_SPARSE);
        sparseIndex.put("indexName", MilvusRetrieveRepository.FIELD_CONTENT_SPARSE);
        sparseIndex.put("metricType", "BM25");
        sparseIndex.put("indexType", "AUTOINDEX");
        for (String scalar : List.of(MilvusRetrieveRepository.FIELD_CHUNK_ID, MilvusRetrieveRepository.FIELD_KNOWLEDGE_ID, MilvusRetrieveRepository.FIELD_KNOWLEDGE_BASE_ID,
                MilvusRetrieveRepository.FIELD_SOURCE_ID, MilvusRetrieveRepository.FIELD_IS_ENABLED)) {
            ObjectNode index = indexParams.addObject();
            index.put("fieldName", scalar);
            index.put("indexName", scalar);
            index.put("indexType", "AUTOINDEX");
        }
        return body;
    }

    List<String> listCollectionsOrThrow() {
        try {
            return client.listCollections();
        } catch (RuntimeException e) {
            log.error("[Milvus] Failed to list collections", e);
            throw new IllegalStateException("failed to list collections: " + e.getMessage(), e);
        }
    }

    /** 集合名前缀过滤：严格长于 base 且以此为前缀。 */
    boolean isPrefixed(String collection) {
        return collection.length() > collectionBaseName.length()
                && collection.startsWith(collectionBaseName);
    }

    private static ObjectNode varcharField(String name, int maxLength, boolean primary) {
        ObjectNode field = Json.object();
        field.put("fieldName", name);
        field.put("dataType", "VarChar");
        if (primary) {
            field.put("isPrimary", true);
        }
        field.putObject("elementTypeParams").put("max_length", maxLength);
        return field;
    }

    private static ObjectNode floatVectorField(String name, int dimension) {
        ObjectNode field = Json.object();
        field.put("fieldName", name);
        field.put("dataType", "FloatVector");
        field.putObject("elementTypeParams").put("dim", dimension);
        return field;
    }
}
