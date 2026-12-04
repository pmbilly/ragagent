package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.knowledge.domain.ExtractChunkPayload;
import com.ragagent.knowledge.domain.QuestionBatchPayload;
import com.ragagent.knowledge.task.queue.JobOutboxChunkExtractQueue;
import com.ragagent.knowledge.task.queue.JobOutboxQuestionGenerationQueue;
import com.ragagent.memory.domain.extraction.MemoryExtractPayload;
import com.ragagent.memory.runtime.JobOutboxMemoryExtractQueue;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 知识/记忆队列 outbox 化后的投递形状：类型、租户、延迟。 */
class JobOutboxQueuesTest {

    private static final long TENANT = 910003L;

    private JdbcTemplate jdbc;
    private JobOutboxWriter writer;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:outbox-queues-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        TestSchema.createTables(jdbc);
        writer = new JobOutboxWriter(jdbc);
    }

    @Test
    @DisplayName("memory/chunk/question 三类投递落 outbox，memory 延迟进 not_before")
    void queuesWriteOutboxRows() {
        new JobOutboxMemoryExtractQueue(writer).enqueue(
                new MemoryExtractPayload(TENANT, "s-1", "sess-1", "m-1", "model", "zh"),
                Duration.ofSeconds(30));
        new JobOutboxChunkExtractQueue(writer).enqueue(
                ExtractChunkPayload.withTracing(TENANT, "c-1", "model", "k-1", 1, 0, null));
        new JobOutboxQuestionGenerationQueue(writer).enqueue(
                QuestionBatchPayload.withTracing(TENANT, "kb-1", "k-1", 3, "zh", 1,
                        List.of("c-1"), 0, "", "", null));

        assertThat(count("memory:extract")).isEqualTo(1);
        assertThat(count("knowledge:chunk-extract")).isEqualTo(1);
        assertThat(count("knowledge:question-gen")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM job_outbox WHERE tenant_id = ?", Integer.class, TENANT))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM job_outbox
                 WHERE job_type = 'memory:extract' AND not_before > now()
                """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM job_outbox
                 WHERE job_type <> 'memory:extract' AND not_before <= now()
                """, Integer.class)).isEqualTo(2);
    }

    private int count(String type) {
        Integer value = jdbc.queryForObject(
                "SELECT count(*) FROM job_outbox WHERE job_type = ?", Integer.class, type);
        return value == null ? 0 : value;
    }
}
