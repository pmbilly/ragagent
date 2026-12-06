package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.ragagent.TestSchema;
import com.ragagent.config.OutboxJobRequest;
import com.ragagent.config.OutboxJobRequestHandler;
import com.ragagent.framework.task.JobOutboxRepository;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.framework.task.OutboxTaskHandler;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** JobRunr handler 的 outbox 状态机：成功 sent、终态失败 dead、租户上下文恢复/清理。 */
class OutboxJobRequestHandlerTest {

    private static final long TENANT = 910003L;

    private JdbcTemplate jdbc;
    private JobOutboxWriter writer;
    private JobOutboxRepository repository;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:outbox-handler-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        TestSchema.createTables(jdbc);
        writer = new JobOutboxWriter(jdbc);
        repository = new JobOutboxRepository(jdbc);
    }

    @Test
    @DisplayName("成功后 outbox 置 sent，handler 看到入队租户")
    void successMarksSent() {
        StubHandler stub = new StubHandler(false);
        OutboxJobRequestHandler handler = new OutboxJobRequestHandler(List.of(stub), repository,
                mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        long outboxId = enqueue("probe");

        handler.run(new OutboxJobRequest(outboxId, TENANT, "probe", "{\"x\":1}", 0), 0);

        assertThat(stub.seenTenant).isEqualTo(TENANT);
        assertThat(status(outboxId)).isEqualTo("sent");
    }

    @Test
    @DisplayName("终态失败后 outbox 置 dead，异常继续上抛给 JobRunr")
    void terminalFailureMarksDead() {
        StubHandler stub = new StubHandler(true);
        OutboxJobRequestHandler handler = new OutboxJobRequestHandler(List.of(stub), repository,
                mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        long outboxId = enqueue("probe");

        assertThatThrownBy(() -> handler.run(
                new OutboxJobRequest(outboxId, TENANT, "probe", "{}", 0), 0))
                .isInstanceOf(IllegalStateException.class);
        assertThat(status(outboxId)).isEqualTo("dead");
    }

    @Test
    @DisplayName("预算内失败：行保持 dispatched，交由 JobRunr 单轮内重试")
    void nonTerminalFailureKeepsRowDispatched() {
        StubHandler stub = new StubHandler(true);
        OutboxJobRequestHandler handler = new OutboxJobRequestHandler(List.of(stub), repository,
                mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        long outboxId = enqueue("probe");
        markDispatched(outboxId);

        assertThatThrownBy(() -> handler.run(
                new OutboxJobRequest(outboxId, TENANT, "probe", "{}", 3), 0))
                .isInstanceOf(IllegalStateException.class);
        assertThat(status(outboxId)).isEqualTo("dispatched");
    }

    @Test
    @DisplayName("maxRetries=3 的终态失败直接置 dead（修复前回 pending 致整个 JobRunr 生命周期再跑）")
    void terminalFailureWithRetryBudgetMarksDeadDirectly() {
        StubHandler stub = new StubHandler(true);
        OutboxJobRequestHandler handler = new OutboxJobRequestHandler(List.of(stub), repository,
                mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        long outboxId = enqueue("probe");
        markDispatched(outboxId);

        assertThatThrownBy(() -> handler.run(
                new OutboxJobRequest(outboxId, TENANT, "probe", "{}", 3), 3))
                .isInstanceOf(IllegalStateException.class);
        assertThat(status(outboxId))
                .as("终态失败必须一次收口为 dead，不得回 pending 触发 relay 再入队")
                .isEqualTo("dead");
    }

    @Test
    @DisplayName("已收口的行被重投时跳过 handler（租约回收产生的重复不重复干活）")
    void duplicateDispatchOnSentRowIsSkipped() {
        StubHandler stub = new StubHandler(false);
        OutboxJobRequestHandler handler = new OutboxJobRequestHandler(List.of(stub), repository,
                mock(com.ragagent.session.qa.budget.TokenBudgetService.class));
        long outboxId = enqueue("probe");

        handler.run(new OutboxJobRequest(outboxId, TENANT, "probe", "{}", 0), 0);
        assertThat(stub.executions).isEqualTo(1);

        handler.run(new OutboxJobRequest(outboxId, TENANT, "probe", "{}", 0), 0);

        assertThat(stub.executions)
                .as("第二次投递必须被 isSent 前置拦下")
                .isEqualTo(1);
    }

    private long enqueue(String type) {
        writer.append(TENANT, type, "{}", null);
        Long id = jdbc.queryForObject(
                "SELECT id FROM job_outbox WHERE job_type = ? AND status = 'pending'",
                Long.class, type);
        return id == null ? 0 : id;
    }

    /** 模拟 relay 领取后的状态（生产侧由 claim 的 SKIP LOCKED 语句一次完成）。 */
    private void markDispatched(long id) {
        jdbc.update("UPDATE job_outbox SET status = 'dispatched', dispatched_at = now() WHERE id = ?", id);
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM job_outbox WHERE id = ?", String.class, id);
    }

    private static final class StubHandler implements OutboxTaskHandler {
        private final boolean fail;
        private long seenTenant;
        private int executions;

        private StubHandler(boolean fail) {
            this.fail = fail;
        }

        @Override
        public String type() {
            return "probe";
        }

        @Override
        public void handle(long outboxId, long tenantId, String payload, boolean terminal) {
            seenTenant = tenantId;
            executions++;
            if (fail) {
                throw new IllegalStateException("boom");
            }
        }
    }
}
