package com.ragagent.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.memory.domain.extraction.MemoryExtractionBatch;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.item.MemoryItemEmbedding;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.vector.MemoryVectors;
import com.ragagent.memory.repository.MemoryRepository;
import com.ragagent.memory.service.MemoryLockedOperations;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Task 12：记忆锁与多表事务的 Service 边界证据。
 *
 * <p>覆盖：异常时多表回滚、行锁持有到事务提交、并发租约只有一个获胜者、
 * 事务返回即可被其他连接看到（提交边界）。记忆域没有 afterCommit 外部动作——
 * Embedding/LLM 调用在事务外层，由业务 Service 在事务返回后编排。</p>
 */
@SpringBootTest
class MemoryTransactionTest {

    private static final long TENANT = 10002L;
    private static final MemoryScope SCOPE = new MemoryScope(TENANT, "web_user:tx-user");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MemoryRepository repository;
    @Autowired
    private MemoryLockedOperations lockedOps;
    @Autowired
    private TransactionTemplate tx;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        for (String table : List.of("memory_item_embeddings", "memory_extraction_sessions",
                "memory_items", "memory_tombstones", "memory_topic_stats", "memory_doc_affinity",
                "memory_subjects")) {
            jdbc.execute("DELETE FROM " + table);
        }
        repository.ensureSubject(SCOPE);
    }

    private MemoryItem item(long id, String content) {
        MemoryItem item = new MemoryItem();
        item.setId(id);
        item.setTenantId(TENANT);
        item.setSubjectId(SCOPE.subjectId());
        item.setKind("fact");
        item.setContent(content);
        item.setTopic("tx");
        item.setNormalizedKey("tx:" + id);
        item.setStatus("active");
        item.setOrigin("manual");
        item.setValidFrom(OffsetDateTime.now());
        repository.createItem(item);
        return item;
    }

    private MemoryItemEmbedding embedding(long itemId) {
        MemoryItemEmbedding row = new MemoryItemEmbedding();
        row.setItemId(itemId);
        row.setModelId(7001L);
        row.setDims(2);
        row.setVector(MemoryVectors.encodeEmbedding(new float[]{1.0f, 0.0f}));
        row.setSourceContent("tx");
        row.setSourceTopic("tx");
        return row;
    }

    @Test
    @DisplayName("异常回滚：条目与向量行一起回滚，不留下半删状态")
    void rollbackRestoresItemAndEmbedding() {
        MemoryItem item = item(920001L, "tx");
        lockedOps.upsertItemEmbedding(SCOPE, embedding(920001L));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            lockedOps.deleteItem(SCOPE, item.getId());
            throw new IllegalStateException("boom after delete");
        })).isInstanceOf(IllegalStateException.class)
                .hasMessage("boom after delete");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory_items WHERE id = ?",
                Integer.class, 920001L)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM memory_item_embeddings WHERE item_id = ?",
                Integer.class, 920001L)).isEqualTo(1);
    }

    @Test
    @DisplayName("行锁持有到事务结束：并发写者被阻塞到先写者提交")
    void subjectLockIsHeldUntilCommit() throws Exception {
        item(920002L, "v0");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch secondDone = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
                lockedOps.updateItemContent(SCOPE, 920002L, "first", "tx:920002", 3);
                locked.countDown();
                try {
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            Future<?> second = pool.submit(() -> {
                try {
                    assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                    lockedOps.updateItemContent(SCOPE, 920002L, "second", "tx:920002", 3);
                    secondDone.countDown();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            assertThat(secondDone.await(300, TimeUnit.MILLISECONDS))
                    .as("第二个写者必须在主体行锁上等待，而不是先完成")
                    .isFalse();
            release.countDown();
            assertThat(secondDone.await(10, TimeUnit.SECONDS)).isTrue();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT content FROM memory_items WHERE id = ?",
                String.class, 920002L)).isEqualTo("second");
    }

    @Test
    @DisplayName("并发租约：两个 worker 同时认领，只有一个拿到会话")
    void concurrentClaimHasSingleWinner() throws Exception {
        lockedOps.enqueuePendingSession(SCOPE, 9001L, Duration.ofSeconds(90));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MemoryExtractionBatch> a = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return lockedOps.claimPendingSessions(SCOPE, 9001L, "lease-A", Duration.ofMinutes(5));
            });
            Future<MemoryExtractionBatch> b = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return lockedOps.claimPendingSessions(SCOPE, 9001L, "lease-B", Duration.ofMinutes(5));
            });
            start.countDown();
            MemoryExtractionBatch first = a.get(10, TimeUnit.SECONDS);
            MemoryExtractionBatch second = b.get(10, TimeUnit.SECONDS);
            long winners = List.of(first, second).stream()
                    .filter(batch -> batch != null && batch.hasSessions())
                    .count();
            assertThat(winners).as("租约只有一个获胜者").isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("提交边界：ops 返回后其他连接立即可见")
    void writeIsVisibleAfterOpsReturns() {
        item(920003L, "before");
        lockedOps.updateItemContent(SCOPE, 920003L, "after", "tx:920003", 4);
        assertThat(jdbc.queryForObject("SELECT content FROM memory_items WHERE id = ?",
                String.class, 920003L)).isEqualTo("after");
    }
}
