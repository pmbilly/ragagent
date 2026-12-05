package com.ragagent.framework.task;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * outbox 中继读取/状态更新端（relay 专用）。
 *
 * <p>查询**不带租户谓词**：relay 必须在 {@code TenantSystemScope} 下运行（跨租户扫描）。
 * 业务写侧仍走 {@link JobOutboxWriter} 的当前事务。</p>
 */
@Component
public final class JobOutboxRepository {

    /** 一条待投递任务。 */
    public record Pending(long id, long tenantId, String jobType, String payload,
                          String dedupeKey, int attempts, int maxRetries) {
    }

    private static final String SELECT_PENDING = """
            SELECT id, tenant_id, job_type, payload, dedupe_key, attempts, max_retries
              FROM public.job_outbox
             WHERE status = 'pending'
               AND (not_before IS NULL OR not_before <= now())
             ORDER BY created_at ASC, id ASC
             LIMIT ?
            """;

    private static final String MARK_DISPATCHED = """
            UPDATE public.job_outbox
               SET status = 'dispatched'
             WHERE id = ? AND status IN ('pending', 'dispatched')
            """;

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

    /** 取已到期 pending 行（调用方负责 system scope）。 */
    public List<Pending> pending(int limit) {
        return jdbc.query(SELECT_PENDING, (rs, rowNum) -> new Pending(
                rs.getLong("id"),
                rs.getLong("tenant_id"),
                rs.getString("job_type"),
                rs.getString("payload"),
                rs.getString("dedupe_key"),
                rs.getInt("attempts"),
                rs.getInt("max_retries")), limit);
    }

    /** relay 已 enqueue（worker 尚未执行）：仍占 dedupe 键。 */
    public void markDispatched(long id) {
        jdbc.update(MARK_DISPATCHED, id);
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
