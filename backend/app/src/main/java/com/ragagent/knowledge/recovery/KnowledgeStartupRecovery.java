package com.ragagent.knowledge.recovery;

import com.ragagent.framework.persistence.IgnoreTenant;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.repository.KnowledgeMaintenanceRepository;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 知识侧的启动恢复：卡在 pending/processing/finalizing/deleting 的解析行复位为 failed，
 * 并取消孤儿 span；summary 的 pending/processing 同样复位。
 *
 * <p>SQL 与状态机语义属于 knowledge 域，boot 只负责启动触发与编排——不要把这两条
 * UPDATE 再搬回 boot。</p>

 * <p><b>系统维护通道（显式声明）</b>：本类由 {@code ApplicationReadyEvent}（应用启动事件）
 * 触发，执行的是<b>有意的全局维护</b>——启动恢复/超时清理需要覆盖全部租户的数据，
 * SQL 不带 tenant 谓词属设计语义而非租户过滤遗漏。JdbcTemplate 直写绕开
 * {@code TenantFilterGuard}（MyBatis 通道守卫）是本类与 guard 的既定边界，非 guard 失效。
 * 若将来引入 PostgreSQL 行级安全（RLS），本类路径必须走 {@code 'system'} 哨兵
 * （fail-closed 策略下不带谓词的 SQL 会被拒）。</p>

 */
@Component
public class KnowledgeStartupRecovery {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeStartupRecovery.class);

    /** 重启中断时写入 {@code error_message} 的文案。 */
    public static final String RESTART_INTERRUPTED_MESSAGE =
            "Task interrupted due to application restart";

    private final KnowledgeMaintenanceRepository maintenance;
    private final KnowledgeSpanRepository spanRepository;

    public KnowledgeStartupRecovery(KnowledgeMaintenanceRepository maintenance,
                                    KnowledgeSpanRepository spanRepository) {
        this.maintenance = maintenance;
        this.spanRepository = spanRepository;
    }

    /** 知识面复位（解析态 + summary 态），两者各自容错、互不影响。 */
    @IgnoreTenant(purpose = "启动恢复：跨租户重置卡住知识")
    public void resetStuck(boolean distributed) {
        try {
            resetStuckKnowledge(distributed);
        } catch (RuntimeException e) {
            log.warn("resetStuck: reset stuck knowledge failed", e);
        }
        try {
            resetStuckSummary(distributed);
        } catch (RuntimeException e) {
            log.warn("resetStuck: reset pending summary tasks failed", e);
        }
    }

    /**
     * 分布式查询条件：可复位状态 + wiki 独槽排除（NOT-EXISTS 子查询）。
     *
     * <p>Lite（{@code distributed=false}）<b>不排除</b> wiki 独槽行：分布式侧的排除理由是
     * 「wiki ingest 独立落库，重启后能收尾」，而单机形态下队列在进程内、随重启消失，
     * <b>没有任何组件会重建触发器</b>（重启后该 wiki op 会一直躺着，文档永远停在
     * finalizing、卡片一直显示「优化中」）。复位为失败让用户可手动重试（重试即重新触发 ingest）。</p>
     */
    private List<Long> listStuckKnowledgeIds(boolean distributed) {
        if (!distributed) {
            return maintenance.listStuckKnowledgeIds(
                    Knowledge.PARSE_PENDING, Knowledge.PARSE_PROCESSING,
                    Knowledge.PARSE_FINALIZING, Knowledge.PARSE_DELETING);
        }
        return maintenance.listStuckKnowledgeIdsDistributed(
                Knowledge.PARSE_PENDING, Knowledge.PARSE_PROCESSING,
                Knowledge.PARSE_FINALIZING, Knowledge.PARSE_DELETING,
                "wiki:ingest", "knowledge_base", "ingest");
    }

    private void resetStuckKnowledge(boolean distributed) {
        if (distributed) {
            return;
        }
        List<Long> stuckIds = listStuckKnowledgeIds(false);
        if (stuckIds.isEmpty()) {
            return;
        }
        int reset = maintenance.resetStuckKnowledge(stuckIds, Knowledge.PARSE_FAILED,
                RESTART_INTERRUPTED_MESSAGE);
        if (reset <= 0) {
            return;
        }
        log.info("Reset {} stuck knowledge parsing tasks to failed state (distributed=false)", reset);
        // 行复位为终态后才取消孤儿 span（防止 UI 在后续手动重试时出现重复的
        // running 子 span；重读成功复位的行，SELECT/UPDATE 缝隙里状态变化的行不误取消）
        List<Long> resetIds = maintenance.listResetKnowledgeIds(
                stuckIds, Knowledge.PARSE_FAILED, RESTART_INTERRUPTED_MESSAGE);
        for (Long knowledgeId : resetIds) {
            int attempt = spanRepository.latestAttempt(knowledgeId);
            if (attempt <= 0) {
                continue;
            }
            long cancelled = spanRepository.cancelAllOpenSpans(knowledgeId, attempt,
                    "SERVER_RESTART", RESTART_INTERRUPTED_MESSAGE);
            if (cancelled > 0) {
                log.info("resetStuck: cancelled {} open span(s) for knowledge {} attempt {}",
                        cancelled, knowledgeId, attempt);
            }
        }
    }

    private void resetStuckSummary(boolean distributed) {
        if (distributed) {
            return;
        }
        int reset = maintenance.resetStuckSummary("failed", "pending", "processing");
        if (reset > 0) {
            log.info("Reset {} stuck summary generation tasks to failed state (distributed=false)",
                    reset);
        }
    }
}
