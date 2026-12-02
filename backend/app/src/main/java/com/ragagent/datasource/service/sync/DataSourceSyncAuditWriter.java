package com.ragagent.datasource.service.sync;

import com.ragagent.audit.api.ActivityAuditRecorder;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.repository.DataSourceRepository;
import com.ragagent.datasource.repository.SyncLogRepository;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 同步审计与尽力而为落库：知识库活动审计、同步状态/日志的降级写。
 *
 * <p>本模块只发"汇总事件"——同步期间的单条变更一律被压掉（{@code suppressed} 参数），
 * 由调用点自己保证只发汇总。降级写失败不影响主流程。</p>
 */
@Service
public class DataSourceSyncAuditWriter {

    static final Logger log = LoggerFactory.getLogger(DataSourceSyncAuditWriter.class);

    private final DataSourceRepository dsRepo;
    private final SyncLogRepository syncLogRepo;
    private final ActivityAuditRecorder activityAudit;

    public DataSourceSyncAuditWriter(DataSourceRepository dsRepo,
                                     SyncLogRepository syncLogRepo,
                                     AuditWritePort auditWritePort) {
        this.dsRepo = dsRepo;
        this.syncLogRepo = syncLogRepo;
        this.activityAudit = new ActivityAuditRecorder(auditWritePort);
    }

    /**
     * 记录一条知识库活动审计（写入规则见 {@code ActivityAuditRecorder}）。
     */
    public void recordKbActivity(long tenantId, String kbId, String action, String targetType,
                          String targetId, String outcome, Map<String, Object> details,
                          ActivityTask task, boolean suppressed) {
        activityAudit.record(
                tenantId,
                "knowledge_base",
                kbId,
                action,
                targetType,
                targetId,
                outcome,
                details,
                task == null ? "" : task.taskId(),
                task == null ? "" : task.trigger(),
                task != null,
                suppressed);
    }

    public void bestEffortUpdate(DataSource ds) {
        bestEffort(() -> dsRepo.update(ds));
    }

    /** 尽力而为地更新同步日志（失败不影响主流程）。 */
    public void bestEffortUpdateLog(SyncLog syncLog) {
        bestEffort(() -> syncLogRepo.update(syncLog));
    }

    static void bestEffort(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            // 写库失败不改变主流程
        }
    }

    /** 构造一个"按字母序"的 details（审计 JSON 的既定键序）。 */
    public static Map<String, Object> mapOf(Object... kv) {
        TreeMap<String, Object> m = new TreeMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    /** 一次同步运行在审计详情里的关联字段。 */
    public record ActivityTask(String taskId, String trigger) {
    }
}
