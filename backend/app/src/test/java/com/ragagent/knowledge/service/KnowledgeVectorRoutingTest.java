package com.ragagent.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.mapper.KnowledgeBaseMapper;
import com.ragagent.knowledge.mapper.KnowledgeMapper;
import com.ragagent.knowledge.service.management.KnowledgeCloneService;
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
 * 写链改道的 H2 钉子：move 的 reuse_vectors 模式把 embeddings 行
 * 的 knowledge_base_id 原地改写并清 tag_id（move 的 UPDATE 语义）；KB clone 经
 * {@code copyIndices} 复制向量行（三态 SourceID 改写：本块 → 目标 chunkID、生成问题保留 qid）。
 * 未绑定 KB 走 postgres 语义直连（不经引擎注册表）——两种绑定状态下行为一致。
 */
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeVectorRoutingTest {

    private static final long TENANT = 10002L;
    private static final long SRC_KB = 201L;
    private static final long DST_KB = 202L;
    private static final long KID = 1001L;
    private static final long CHUNK_ID = 3001L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KnowledgeMoveService moveService;
    @Autowired
    private KnowledgeCloneService cloneService;
    @Autowired
    private KnowledgeBaseMapper kbMapper;
    @Autowired
    private KnowledgeMapper knowledgeMapper;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("user-1"), "owner", false, "user-1", false);
    }

    private KnowledgeBase kb(long id, String name) {
        KnowledgeBase k = new KnowledgeBase();
        k.setId(id);
        k.setName(name);
        k.setTenantId(TENANT);
        k.setType("document");
        kbMapper.insert(k);
        return k;
    }

    private long knowledge(long id, long kbId, Long embeddingModelId) {
        Knowledge k = new Knowledge();
        k.setId(id);
        k.setTenantId(TENANT);
        k.setKnowledgeBaseId(kbId);
        k.setType("file");
        k.setTitle("doc " + id);
        k.setEmbeddingModelId(embeddingModelId);
        knowledgeMapper.insert(k);
        return id;
    }

    private void insertEmbedding(String sourceId, Long chunkId, Long knowledgeId, Long kbId,
                                 Long tagId) {
        jdbc.update("INSERT INTO embeddings (created_at, updated_at, source_id, source_type, "
                + "chunk_id, knowledge_id, knowledge_base_id, tag_id, content, is_enabled, "
                + "dimension, embedding) VALUES (CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, "
                + "?, 0, ?, ?, ?, ?, 'x', TRUE, 2, '[1,2]')", sourceId, chunkId, knowledgeId,
                kbId, tagId);
    }

    @Test
    void moveWithReuseVectorsRelocatesEmbeddingRows() {
        long srcKb = SRC_KB;
        long dstKb = DST_KB;
        kb(srcKb, "src");
        kb(dstKb, "dst");
        // move 校验：knowledge 的嵌入模型必须与源 KB 一致
        jdbc.update("UPDATE knowledge_bases SET embedding_model_id = 1 WHERE id = ?", srcKb);
        long kId = KID;
        knowledge(kId, srcKb, 1L);
        insertEmbedding(Long.toString(kId), CHUNK_ID, kId, srcKb, 9L);
        insertEmbedding(kId + "-q1", CHUNK_ID, kId, srcKb, null);

        moveService.startKnowledgeMove(TENANT, "mv-1", List.of(Long.toString(kId)),
                Long.toString(srcKb), Long.toString(dstKb),
                "reuse_vectors");
        awaitProgress("mv-1", () -> {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM embeddings WHERE knowledge_base_id = ?", Integer.class, dstKb);
            return count != null && count == 2;
        });

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT knowledge_base_id, tag_id FROM embeddings WHERE knowledge_id = ? "
                        + "ORDER BY source_id", kId);
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("KNOWLEDGE_BASE_ID")).as("move.go：knowledge_base_id 改写")
                    .isEqualTo(dstKb);
            assertThat(r.get("TAG_ID")).as("move.go：tag_id 清空").isNull();
        });
        Integer leftovers = jdbc.queryForObject(
                "SELECT COUNT(*) FROM embeddings WHERE knowledge_base_id = ?", Integer.class, srcKb);
        assertThat(leftovers).isEqualTo(0);
    }

    @Test
    void cloneCopiesEmbeddingRowsWithRewrittenIds() {
        long srcKb = SRC_KB;
        long dstKb = DST_KB;
        KnowledgeBase source = kb(srcKb, "src");
        KnowledgeBase dst = kb(dstKb, "dst");
        dst.setEmbeddingModelId(1L);
        jdbc.update("UPDATE knowledge_bases SET embedding_model_id = 1 WHERE id = ?", dstKb);
        long kId = KID;
        knowledge(kId, srcKb, 1L);
        // clone preflight：源知识必须 completed
        jdbc.update("UPDATE knowledges SET parse_status = 'completed' WHERE id = ?", kId);
        jdbc.update("INSERT INTO chunks (id, tenant_id, knowledge_id, knowledge_base_id, "
                + "content, chunk_index, is_enabled, chunk_type, start_at, end_at, "
                + "created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, 'body', 0, TRUE, 'text', 0, 0, CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP)", CHUNK_ID, TENANT, kId, srcKb);
        // 常规 chunk 的 source_id == chunk_id（copyIndices 三态改写的"本块"分支）
        insertEmbedding(Long.toString(CHUNK_ID), CHUNK_ID, kId, srcKb, null);

        cloneService.startKBClone(TENANT, "clone-1", Long.toString(srcKb),
                Long.toString(dstKb), false, "5001");
        awaitProgress("clone-1", () -> {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM embeddings WHERE knowledge_base_id = ?", Integer.class, dstKb);
            return count != null && count == 1;
        });

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT source_id, chunk_id, knowledge_id, knowledge_base_id, tag_id "
                        + "FROM embeddings WHERE knowledge_base_id = ?", dstKb);
        // 目标行：knowledge_id 改写为克隆出的新知识 id；source_id/chunk_id 改写为目标
        // chunkID；tag_id 不复制（不在克隆列集内）；is_enabled 省略（H2 列无默认值为 NULL）
        List<Long> dstKnowledgeIds = jdbc.queryForList(
                "SELECT id FROM knowledges WHERE knowledge_base_id = ?", Long.class, dstKb);
        System.out.printf("[diag] embeddings row=%s dstKnowledgeIds=%s sourceKbId=%s dstKbId=%s%n",
                row, dstKnowledgeIds, srcKb, dstKb);
        assertThat(dstKnowledgeIds).as("dst 知识行数").hasSize(1);
        assertThat(row.get("KNOWLEDGE_ID")).isEqualTo(dstKnowledgeIds.get(0));
        assertThat(row.get("SOURCE_ID")).isEqualTo(String.valueOf(row.get("CHUNK_ID")))
                .as("本块 → 目标 chunkID");
        assertThat(row.get("KNOWLEDGE_BASE_ID")).isEqualTo(dstKb);
        assertThat(row.get("TAG_ID")).isNull();
        // 源行不动
        Integer srcRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM embeddings WHERE knowledge_base_id = ?", Integer.class, srcKb);
        assertThat(srcRows).isEqualTo(1);
        assertThat(source.getId()).isEqualTo(srcKb);
    }

    private void awaitProgress(String taskId, java.util.function.BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        Object move = moveService.getKnowledgeMoveProgress(taskId);
        Object clone = cloneService.getKBCloneProgress(taskId);
        throw new IllegalStateException("async vector routing did not settle in time; move=" + move
                + " clone=" + clone);
    }
}
