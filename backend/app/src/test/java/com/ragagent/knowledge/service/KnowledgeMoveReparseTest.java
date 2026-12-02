package com.ragagent.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.service.management.KnowledgeMoveService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * move 的 reparse 模式的 H2 钉子。覆盖 {@link com.ragagent.knowledge.service.management.KnowledgeMoveService}
 * 的 {@code moveKnowledgeReparse} + {@code enqueueMovedKnowledge}：
 *
 * <ol>
 *   <li>源侧资源清理——向量行、chunks 行、源图谱命名空间；</li>
 *   <li>标签关联清空（标签是 KB 作用域的）；</li>
 *   <li>行改写到目标 KB 的待解析态（kb/嵌入模型/parse_status/error/enable/description/
 *       processed_at/storage_size）并按 delta 扣减租户存储用量；</li>
 *   <li>重新解析入队（目标 KB 的配置在重新解析时生效）。</li>
 * </ol>
 *
 * <p>断言只钉 worker 不会改写的列（kb_id / embedding_model_id / description / storage_size /
 * 资源删除），parse_status 只要求"已从 completed 复位"——入队后的解析是异步的，在 H2 里必然
 * 失败（无模型/无文件），失败路径只改 parse_status 与 error_message。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeMoveReparseTest {

    private static final long TENANT = 10002L;
    private static final long SRC_KB = 501L;
    private static final long DST_KB = 502L;
    private static final long EMB = 801L;
    private static final long DOC = 1001L;
    private static final long C1 = 2001L;
    private static final long C2 = 2002L;
    private static final long TAG = 9001L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KnowledgeMoveService moveService;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        jdbc.update("INSERT INTO tenants (id, name, storage_used) VALUES (?, 't', 1000)", TENANT);
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("user-1"), "owner", false,
                "user-1", false);
    }

    private long kb(long id, String name, Long embeddingModelId) {
        jdbc.update("INSERT INTO knowledge_bases (id, tenant_id, name, type, description, "
                        + "embedding_model_id, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 'document', '', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, TENANT, name, embeddingModelId);
        return id;
    }

    private long knowledge(long kbId) {
        long id = DOC;
        jdbc.update("INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source, "
                        + "parse_status, embedding_model_id, description, storage_size, "
                        + "enable_status, summary_status, folder_path, processed_at, "
                        + "created_at, updated_at) "
                        + "VALUES (?, ?, ?, 'file', 'doc', 'file', 'completed', ?, "
                        + "'old description', 1000, 'enabled', 'none', '', CURRENT_TIMESTAMP, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, TENANT, kbId, EMB);
        return id;
    }

    private void insertChunk(long id, long knowledgeId, long kbId) {
        jdbc.update("INSERT INTO chunks (id, tenant_id, knowledge_id, knowledge_base_id, content, "
                        + "chunk_index, is_enabled, chunk_type, start_at, end_at, created_at, "
                        + "updated_at) VALUES (?, ?, ?, ?, 'body', 0, TRUE, 'text', 0, 0, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", id, TENANT, knowledgeId, kbId);
    }

    private void insertEmbedding(String sourceId, long chunkId, long knowledgeId, long kbId) {
        jdbc.update("INSERT INTO embeddings (created_at, updated_at, source_id, source_type, "
                        + "chunk_id, knowledge_id, knowledge_base_id, tag_id, content, is_enabled, "
                        + "dimension, embedding) VALUES (CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, "
                        + "?, 0, ?, ?, ?, NULL, 'x', TRUE, 2, '[1,2]')",
                sourceId, chunkId, knowledgeId, kbId);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    @Test
    void reparseMoveCleansSourceAndRewritesRowForTargetKb() {
        kb(SRC_KB, "src", EMB);
        kb(DST_KB, "dst", EMB);
        long kId = knowledge(SRC_KB);
        insertChunk(C1, kId, SRC_KB);
        insertChunk(C2, kId, SRC_KB);
        insertEmbedding(IdCodec.format(C1), C1, kId, SRC_KB);
        insertEmbedding(IdCodec.format(kId) + "-q1", C1, kId, SRC_KB);
        jdbc.update("INSERT INTO knowledge_tag_relations (knowledge_id, tag_id) VALUES (?, ?)",
                kId, TAG);

        moveService.startKnowledgeMove(TENANT, "mv-rep", List.of(IdCodec.format(kId)),
                IdCodec.format(SRC_KB), IdCodec.format(DST_KB), "reparse");
        awaitMoveSettled("mv-rep", kId, DST_KB);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT knowledge_base_id, embedding_model_id, parse_status, description, "
                        + "storage_size, processed_at FROM knowledges WHERE id = ?", kId);
        // 1) 行落在目标 KB 的待解析态（reparse 落库字段集如下）
        assertThat(row.get("KNOWLEDGE_BASE_ID")).isEqualTo(DST_KB);
        assertThat(row.get("EMBEDDING_MODEL_ID")).isEqualTo(EMB).as("嵌入模型随目标 KB");
        assertThat(row.get("DESCRIPTION")).isEqualTo("");
        assertThat(((Number) row.get("STORAGE_SIZE")).longValue()).isZero();
        assertThat(row.get("PROCESSED_AT")).isNull();
        assertThat(row.get("PARSE_STATUS")).isNotEqualTo("completed").as("重新解析已复位");
        // 2) 源侧资源清空（向量 + chunks + 标签关联）
        assertThat(count("SELECT COUNT(*) FROM embeddings WHERE knowledge_id = ?", kId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM chunks WHERE knowledge_id = ? AND deleted_at IS NULL",
                kId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM knowledge_tag_relations WHERE knowledge_id = ?", kId))
                .isZero();
        // 3) 租户存储用量按 delta 扣减（UpdateKnowledgeForTransfer 的 storage_used += after-before）
        assertThat(count("SELECT storage_used FROM tenants WHERE id = ?", TENANT)).isZero();
        // 4) 进度终态
        var progress = moveService.getKnowledgeMoveProgress("mv-rep");
        assertThat(progress).isNotNull();
        assertThat(progress.status()).isEqualTo("completed");
    }

    @Test
    void reparseMoveKeepsZeroStorageUntouched() {
        kb(SRC_KB, "src", EMB);
        kb(DST_KB, "dst", EMB);
        long kId = knowledge(SRC_KB);
        jdbc.update("UPDATE knowledges SET storage_size = 0 WHERE id = ?", kId);

        moveService.startKnowledgeMove(TENANT, "mv-rep2", List.of(IdCodec.format(kId)),
                IdCodec.format(SRC_KB), IdCodec.format(DST_KB), "reparse");
        awaitMoveSettled("mv-rep2", kId, DST_KB);

        assertThat(count("SELECT storage_used FROM tenants WHERE id = ?", TENANT))
                .isEqualTo(1000).as("storage_size=0 时不动租户用量");
        assertThat(jdbc.queryForObject("SELECT knowledge_base_id FROM knowledges WHERE id = ?",
                Long.class, kId)).isEqualTo(DST_KB);
    }

    /**
     * 等这条搬移落地：行已挂到目标 KB（kb_id 改写与 parse_status=pending 是同一条 UPDATE，
     * 故 kb_id 到目标即证明行改写已提交）。入队后的异步解析随后自行推进 parse_status。
     */
    private void awaitMoveSettled(String taskId, long knowledgeId, long targetKbId) {
        long deadline = System.currentTimeMillis() + 10_000;
        Long currentKb = null;
        while (System.currentTimeMillis() < deadline) {
            currentKb = jdbc.queryForObject(
                    "SELECT knowledge_base_id FROM knowledges WHERE id = ?", Long.class,
                    knowledgeId);
            if (currentKb != null && currentKb == targetKbId) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("move did not settle in time; kb_id=" + currentKb
                + " move=" + moveService.getKnowledgeMoveProgress(taskId));
    }
}
