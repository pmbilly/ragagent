package com.ragagent.retrieval.engine;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.framework.persistence.DatabaseDialects;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.retrieval.api.IndexRow;
import com.ragagent.retrieval.api.VectorIndexStore;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/**
 * postgres 检索引擎的 embeddings 索引写面（写/删/更新），与读侧
 * {@link PgVectorRetrieveRepository} 同属引擎存储层。
 *
 * <p>halfvec 写入：PG 需 {@code ?::halfvec} 强转（pgvector 类型，PG JDBC 无内建映射）；
 * 测试库 H2 退化为 VARCHAR 存储（H2 分支的 MERGE 语义近似 ON CONFLICT DO NOTHING——
 * H2 无 DO NOTHING 形态，命中 KEY 时覆盖；两侧的调用方都是"先删后插"，无命中场景）。</p>
 * <p><b>source_id 契约</b>：chunk 行 = chunkID（无前缀）；生成问题行 =
 * {@code chunkID-qID}（超 64 字节折叠 {@code chunkID-q<sha256 前 12 字节 hex>}，
 */
public class VectorStoreService implements VectorIndexStore {


    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public VectorStoreService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.postgres = DatabaseDialects.isPostgres(jdbc);
    }

    /**
     * {@code INSERT ... ON CONFLICT DO NOTHING}（source_id+source_type
     * 唯一）；向量按行序对应（rows[i] ↔ vectors[i]）。调用方负责先删旧行
     * （{@link #deleteByChunkId} / {@link #deleteByKnowledgeId} / {@link #deleteBySourceId}），
     */
    public void saveIndexRows(List<IndexRow> rows, List<float[]> vectors) {
        // K10b（登记）：按位置配行的最后一道闸——错位/少条到此为止，不静默写错行。
        if (rows == null || vectors == null || rows.size() != vectors.size()) {
            throw new IllegalStateException("index rows/vectors size mismatch: rows="
                    + (rows == null ? "null" : rows.size()) + " vectors="
                    + (vectors == null ? "null" : vectors.size()));
        }
        if (rows.isEmpty()) {
            return;
        }
        long tenantId = requireSingleTenant(rows);
        String sql = postgres
                ? "INSERT INTO embeddings (created_at, updated_at, source_id, source_type, chunk_id, "
                  + "knowledge_id, knowledge_base_id, tenant_id, tag_id, content, is_enabled, dimension, "
                  + "embedding, id) "
                  + "VALUES (?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?::halfvec, ?) "
                  + "ON CONFLICT (source_id, source_type) DO NOTHING"
                : "MERGE INTO embeddings (created_at, updated_at, source_id, source_type, chunk_id, "
                  + "knowledge_id, knowledge_base_id, tenant_id, tag_id, content, is_enabled, dimension, "
                  + "embedding, id) "
                  + "KEY(source_id, source_type) VALUES (?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        Timestamp now = Timestamp.from(Instant.now());
        List<Integer> indexes = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            indexes.add(i);
        }
        jdbc.batchUpdate(sql, indexes, indexes.size(), (ps, idx) -> {
            IndexRow r = rows.get(idx);
            float[] vector = vectors.get(idx);
            ps.setTimestamp(1, now);
            ps.setTimestamp(2, now);
            ps.setString(3, r.sourceId());
            ps.setLong(4, IdCodec.required(r.chunkId(), "chunk_id"));
            ps.setLong(5, IdCodec.required(r.knowledgeId(), "knowledge_id"));
            ps.setLong(6, IdCodec.required(r.knowledgeBaseId(), "knowledge_base_id"));
            ps.setLong(7, tenantId);
            setNullableLong(ps, 8, IdCodec.optional(r.tagId(), "tag_id"));
            ps.setString(9, r.content());
            ps.setBoolean(10, r.isEnabled());
            ps.setInt(11, vector.length);
            // PG 侧 SQL 带 ?::halfvec 强转（pgvector 提供 text→halfvec cast），
            // String 参数经服务端 cast 入库；H2 走 MERGE 直接存字符串
            ps.setString(12, toHalfvecLiteral(vector));
            ps.setLong(13, IdWorker.getId());
        });
    }

    /**
     * embeddings 的租户归属取自权威父行 {@code knowledge_bases.tenant_id}
     * （同一批写入必须同一租户；任一知识库缺失即失败，不猜归属）。
     */
    public long requireTenantForKnowledgeBase(String knowledgeBaseId) {
        if (knowledgeBaseId == null || knowledgeBaseId.isEmpty()) {
            throw new IllegalStateException("embeddings 缺少 knowledge_base_id，无法确定租户归属");
        }
        return requireTenantForKnowledgeBases(List.of(knowledgeBaseId));
    }

    private long requireSingleTenant(List<IndexRow> rows) {
        LinkedHashSet<String> kbIds = new LinkedHashSet<>();
        for (IndexRow row : rows) {
            if (row.knowledgeBaseId() == null || row.knowledgeBaseId().isEmpty()) {
                throw new IllegalStateException("embeddings 行缺少 knowledge_base_id，无法确定租户归属");
            }
            kbIds.add(row.knowledgeBaseId());
        }
        return requireTenantForKnowledgeBases(List.copyOf(kbIds));
    }

    private long requireTenantForKnowledgeBases(List<String> kbIds) {
        List<Long> parsed = new ArrayList<>(kbIds.size());
        for (String kbId : kbIds) {
            parsed.add(IdCodec.required(kbId, "knowledge_base_id"));
        }
        String placeholders = String.join(",", Collections.nCopies(parsed.size(), "?"));
        Map<Long, Long> found = new LinkedHashMap<>();
        jdbc.query("SELECT id, tenant_id FROM knowledge_bases WHERE id IN (" + placeholders + ")",
                (RowCallbackHandler) rs -> found.put(rs.getLong("id"), rs.getLong("tenant_id")),
                parsed.toArray());
        for (String kbId : kbIds) {
            if (!found.containsKey(IdCodec.optional(kbId, "knowledge_base_id"))) {
                throw new IllegalStateException("知识库不存在，无法确定 embeddings 租户归属: " + kbId);
            }
        }
        Set<Long> tenants = new HashSet<>(found.values());
        if (tenants.size() != 1) {
            throw new IllegalStateException("同一批 embeddings 跨租户（" + tenants + "）：" + kbIds);
        }
        return tenants.iterator().next();
    }

    /** {@code DELETE WHERE chunk_id IN (...)}（含生成问题/相似问行）。 */
    public void deleteByChunkId(List<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        Object[] ids = chunkIds.stream()
                .map(id -> (Object) IdCodec.required(id, "chunk_id")).toArray();
        String placeholders = String.join(",", Collections.nCopies(ids.length, "?"));
        jdbc.update("DELETE FROM embeddings WHERE chunk_id IN (" + placeholders + ")", ids);
    }

    /** {@code DELETE WHERE source_id IN (...)}（删除问题行）。 */
    public void deleteBySourceId(List<String> sourceIds) {
        if (sourceIds == null || sourceIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", Collections.nCopies(sourceIds.size(), "?"));
        jdbc.update("DELETE FROM embeddings WHERE source_id IN (" + placeholders + ")",
                sourceIds.toArray());
    }

    /** {@code DELETE WHERE knowledge_id IN (...)}。 */
    public void deleteByKnowledgeId(List<String> knowledgeIds) {
        if (knowledgeIds == null || knowledgeIds.isEmpty()) {
            return;
        }
        Object[] ids = knowledgeIds.stream()
                .map(id -> (Object) IdCodec.required(id, "knowledge_id")).toArray();
        String placeholders = String.join(",", Collections.nCopies(ids.length, "?"));
        jdbc.update("DELETE FROM embeddings WHERE knowledge_id IN (" + placeholders + ")", ids);
    }

    /**
     * 按启用态分组批量更新
     * {@code UPDATE embeddings SET is_enabled = ? WHERE chunk_id IN (...)}。
     */
    public void batchUpdateChunkEnabledStatus(Map<String, Boolean> chunkStatusMap) {
        if (chunkStatusMap == null || chunkStatusMap.isEmpty()) {
            return;
        }
        List<String> enabledIds = new ArrayList<>();
        List<String> disabledIds = new ArrayList<>();
        for (Map.Entry<String, Boolean> e : chunkStatusMap.entrySet()) {
            if (Boolean.TRUE.equals(e.getValue())) {
                enabledIds.add(e.getKey());
            } else {
                disabledIds.add(e.getKey());
            }
        }
        if (!enabledIds.isEmpty()) {
            updateEnabledStatus(enabledIds, true);
        }
        if (!disabledIds.isEmpty()) {
            updateEnabledStatus(disabledIds, false);
        }
    }

    private void updateEnabledStatus(List<String> chunkIds, boolean enabled) {
        Object[] args = new Object[chunkIds.size() + 1];
        args[0] = enabled;
        for (int i = 0; i < chunkIds.size(); i++) {
            args[i + 1] = IdCodec.required(chunkIds.get(i), "chunk_id");
        }
        String placeholders = String.join(",", Collections.nCopies(chunkIds.size(), "?"));
        jdbc.update("UPDATE embeddings SET is_enabled = ? WHERE chunk_id IN (" + placeholders + ")", args);
    }

    /**
     * 按 tagId 分组批量更新
     * {@code UPDATE embeddings SET tag_id = ? WHERE chunk_id IN (...)}。
     */
    public void batchUpdateChunkTagId(Map<String, String> chunkTagMap) {
        if (chunkTagMap == null || chunkTagMap.isEmpty()) {
            return;
        }
        Map<Long, List<Long>> groups = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : chunkTagMap.entrySet()) {
            Long tagId = IdCodec.optional(e.getValue(), "tag_id");
            List<Long> ids = groups.computeIfAbsent(tagId == null ? 0L : tagId,
                    k -> new ArrayList<>());
            ids.add(IdCodec.required(e.getKey(), "chunk_id"));
        }
        for (Map.Entry<Long, List<Long>> e : groups.entrySet()) {
            List<Long> chunkIds = e.getValue();
            String placeholders = String.join(",", Collections.nCopies(chunkIds.size(), "?"));
            Object[] args = new Object[chunkIds.size() + 1];
            args[0] = e.getKey() == 0L ? null : e.getKey();
            for (int i = 0; i < chunkIds.size(); i++) {
                args[i + 1] = chunkIds.get(i);
            }
            jdbc.update("UPDATE embeddings SET tag_id = ? WHERE chunk_id IN (" + placeholders + ")", args);
        }
    }

    /** 端口面：实例方法转静态实现（静态版留给引擎内部调用）。 */
    @Override
    public long estimateStorageSize(List<IndexRow> rows, int dimension) {
        return estimateStorageSizeStatic(rows, dimension);
    }

    /**
     * content 字节 + dim×2（halfvec）+ 200 元数据开销 + 2×向量字节（HNSW 开销）。
     */
    public static long estimateStorageSizeStatic(List<IndexRow> rows, int dimension) {
        long total = 0;
        for (IndexRow row : rows) {
            long contentSize = row.content() == null ? 0
                    : row.content().getBytes(StandardCharsets.UTF_8).length;
            long vectorSize = dimension > 0 ? (long) dimension * 2 : 0;
            total += contentSize + vectorSize + 200 + vectorSize * 2;
        }
        return total;
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    /** halfvec 文本形态：[0.1,0.2,...] */
    private static String toHalfvecLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
