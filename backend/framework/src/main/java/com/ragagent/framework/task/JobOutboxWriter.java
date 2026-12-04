package com.ragagent.framework.task;

import com.ragagent.framework.persistence.Ids;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 事务性 outbox 写入端：把“提交后要执行的任务”与业务写在同一事务里落库。
 *
 * <p><b>为什么不是直接 enqueue JobRunr</b>：JobRunr OSS 的 SQL Storage 每次操作自取连接并提交，
 * 不加入 Spring 事务；直接 enqueue 会在业务回滚时留下任务，或业务提交后进程崩溃丢任务。
 * 本类只写 {@code job_outbox} 行，relay（提交后/轮询）再把 pending 行投给 JobRunr。</p>
 *
 * <p><b>调用约束</b>：必须在已开启的 Spring 事务内调用（{@link JdbcTemplate} 会复用事务连接）；
 * 本类不自行开事务——否则又回到“入队独立提交”的老问题。handler 必须幂等（at-least-once）。</p>
 */
@Component
public final class JobOutboxWriter {

    private static final String INSERT = """
            INSERT INTO public.job_outbox
                (id, tenant_id, job_type, payload, dedupe_key, status, attempts, created_at, not_before, max_retries)
            VALUES (?, ?, ?, ?, ?, 'pending', 0, now(), ?, ?)
            """;

    private final JdbcTemplate jdbc;

    public JobOutboxWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 追加一条待投递任务。
     *
     * @param tenantId    任务归属租户（必须 &gt; 0；后台 worker 据此恢复租户上下文）
     * @param jobType     relay/handler 分派键
     * @param payloadJson 已序列化的任务载荷
     * @param dedupeKey   可选去重键；relay 侧按它做幂等/合并
     */
    public boolean append(long tenantId, String jobType, String payloadJson, String dedupeKey) {
        return append(tenantId, jobType, payloadJson, dedupeKey, Duration.ZERO, 3);
    }

    /** 带首次执行延迟的投递（relay 只取 not_before 已到期的行）。 */
    public boolean append(long tenantId, String jobType, String payloadJson, String dedupeKey,
            Duration delay) {
        return append(tenantId, jobType, payloadJson, dedupeKey, delay, 3);
    }

    /** 完整投递：延迟 + 重试预算；dedupeKey 冲突（已有 pending 同键）返回 false。 */
    public boolean append(long tenantId, String jobType, String payloadJson, String dedupeKey,
            Duration delay, int maxRetries) {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("job_outbox.tenant_id must be positive");
        }
        if (jobType == null || jobType.isBlank()) {
            throw new IllegalArgumentException("job_outbox.job_type must not be blank");
        }
        if (payloadJson == null || payloadJson.isBlank()) {
            throw new IllegalArgumentException("job_outbox.payload must not be blank");
        }
        Duration effective = delay == null || delay.isNegative()
                ? Duration.ZERO : delay;
        Timestamp notBefore = Timestamp.from(Instant.now().plus(effective));
        try {
            jdbc.update(INSERT, Ids.next(), tenantId, jobType, payloadJson, dedupeKey, notBefore,
                    Math.max(maxRetries, 0));
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }
}
