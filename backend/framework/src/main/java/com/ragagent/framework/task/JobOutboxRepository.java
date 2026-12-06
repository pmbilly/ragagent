package com.ragagent.framework.task;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * outbox 中继的领取/状态更新端（relay 专用）。
 *
 * <p>查询**不带租户谓词**：relay 必须在 {@code TenantSystemScope} 下运行（跨租户扫描）。
 * 业务写侧仍走 {@link JobOutboxWriter} 的当前事务。</p>
 *
 * <p><b>多副本安全</b>：{@link #claim(int)} 用 {@code FOR UPDATE SKIP LOCKED} 一次完成
 * "选中 + 置 dispatched"，并发的中继拿到不相交的 id 集合；领取时写 {@code dispatched_at}
 * 作为租约，{@link #reclaimExpired(OffsetDateTime)} 把超时未收口的行退回 pending。
 * 因此 worker 侧可以多副本，中继本身也不再依赖"只跑一个实例"。</p>
 */
@Component
public final class JobOutboxRepository {

    /** 一条待投递任务。 */
    public record Pending(long id, long tenantId, String jobType, String payload,
                          String dedupeKey, int attempts, int maxRetries) {
    }

    /**
     * 原子领取：子查询按 FIFO 选到期行并加行锁（跳过已被其他中继锁住的行），
     * 外层 UPDATE 直接把状态推到 dispatched 并写租约，RETURNING 带出投递所需字段。
     *
     * <p>PostgreSQL 专有语法（SKIP LOCKED / RETURNING）：H2 单测不走本方法，
     * 覆盖在 {@code JobOutboxExecutionIT}。</p>
     */
    private static final String CLAIM = """
            UPDATE public.job_outbox
               SET status = 'dispatched', dispatched_at = now()
             WHERE id IN (
                 SELECT id FROM public.job_outbox
                  WHERE status = 'pending'
                    AND (not_before IS NULL OR not_before <= now())
                  ORDER BY created_at ASC, id ASC
                  LIMIT ?
                  FOR UPDATE SKIP LOCKED)
            RETURNING id, tenant_id, job_type, payload, dedupe_key, attempts, max_retries
            """;

    /** 租约超时且还有重试预算：退回 pending 由下一轮重投。 */
    private static final String RECLAIM_TO_PENDING = """
            UPDATE public.job_outbox
               SET status = 'pending', attempts = attempts + 1, dispatched_at = NULL,
                   last_error = 'dispatch lease expired'
             WHERE status = 'dispatched' AND sent_at IS NULL AND dispatched_at < ?
               AND attempts + 1 < max_retries
            """;

    /** 租约超时且重试预算已耗尽：直接置 dead，不再无限重投。 */
    private static final String RECLAIM_TO_DEAD = """
            UPDATE public.job_outbox
               SET status = 'dead', attempts = attempts + 1, dispatched_at = NULL,
                   last_error = 'dispatch lease expired'
             WHERE status = 'dispatched' AND sent_at IS NULL AND dispatched_at < ?
               AND attempts + 1 >= max_retries
            """;

    private static final String IS_SENT =
            "SELECT COUNT(1) FROM public.job_outbox WHERE id = ? AND status = 'sent'";

    private static final String MARK_SENT = """
            UPDATE public.job_outbox
               SET status = 'sent', sent_at = now()
             WHERE id = ? AND status IN ('pending', 'dispatched')
            """;

    private static final String MARK_FAILED = """
            UPDATE public.job_outbox
               SET attempts = attempts + 1,
                   last_error = ?,
                   status = CASE WHEN attempts + 1 >= ? THEN 'dead' ELSE 'pending' END
             WHERE id = ? AND status IN ('pending', 'dispatched')
            """;

    private static final String MARK_DEAD = """
            UPDATE public.job_outbox
               SET attempts = attempts + 1,
                   last_error = ?,
                   status = 'dead'
             WHERE id = ? AND status IN ('pending', 'dispatched')
            """;

    private final JdbcTemplate jdbc;

    public JobOutboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 原子领取一批到期任务并写租约（调用方负责 system scope）。
     *
     * <p>返回的行状态已是 {@code dispatched}，调用方 enqueue 成功后**不需要**再标记；
     * enqueue 失败走 {@link #markFailed}。</p>
     */
    public List<Pending> claim(int limit) {
        return jdbc.query(CLAIM, (rs, rowNum) -> new Pending(
                rs.getLong("id"),
                rs.getLong("tenant_id"),
                rs.getString("job_type"),
                rs.getString("payload"),
                rs.getString("dedupe_key"),
                rs.getInt("attempts"),
                rs.getInt("max_retries")), limit);
    }

    /**
     * 回收租约超时仍未收口的行：有预算的退回 pending，预算耗尽的置 dead。
     *
     * @param cutoff 早于该时刻的 {@code dispatched_at} 视为过期（= now - 租约时长）
     * @return 本次回收的行数
     */
    public int reclaimExpired(OffsetDateTime cutoff) {
        return jdbc.update(RECLAIM_TO_PENDING, cutoff) + jdbc.update(RECLAIM_TO_DEAD, cutoff);
    }

    /** 该行是否已收口（供 handler 做重复投递幂等前置）。 */
    public boolean isSent(long id) {
        Integer count = jdbc.queryForObject(IS_SENT, Integer.class, id);
        return count != null && count > 0;
    }

    /** handler 成功。 */
    public void markSent(long id) {
        jdbc.update(MARK_SENT, id);
    }

    /** enqueue 失败：累加 attempts，达到上限转 dead（保留行供排查）。 */
    public void markFailed(long id, String error, int maxAttempts) {
        String reason = error == null ? "" : error.length() > 1000 ? error.substring(0, 1000) : error;
        jdbc.update(MARK_FAILED, reason, maxAttempts, id);
    }

    /**
     * worker 终态失败：直接置 dead，**不回 pending**。
     *
     * <p>回 pending 会让 relay 再入队、整个 JobRunr 生命周期（1 + maxRetries 次执行）
     * 重跑一遍——maxRetries=3 时确定性失败任务最多执行约 12 次，wiki 死信归档 3 行。
     * JobRunr 单轮内已有自己的重试预算，轮与轮之间不再叠加。</p>
     */
    public void markDead(long id, String error) {
        String reason = error == null ? "" : error.length() > 1000 ? error.substring(0, 1000) : error;
        jdbc.update(MARK_DEAD, reason, id);
    }
}
