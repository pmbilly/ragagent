package com.ragagent.knowledge.wiki.service.page;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.WikiPageIssue;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiStats;
import com.ragagent.knowledge.wiki.repository.WikiPageRepository;
import com.ragagent.knowledge.wiki.service.ingest.support.WikiPendingOpsCounter;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * KB 级统计读取：各类型计数、孤儿页、总链接数、最近更新、待处理任务与 issue。
 *
 * <p>best-effort：pending/active/issue 查询失败只记 warn，返回默认值。</p>
 */
final class WikiPageStatsReader {

    private static final Logger log = LoggerFactory.getLogger(WikiPageStatsReader.class);

    private final WikiPageRepository repo;
    private final LongFunction<List<WikiPageIssue>> pendingIssuesLoader;
    private final ObjectProvider<WikiPendingOpsCounter> pendingOps;
    private final ObjectProvider<WikiActiveFlag> activeFlag;

    WikiPageStatsReader(WikiPageRepository repo,
            LongFunction<List<WikiPageIssue>> pendingIssuesLoader,
            ObjectProvider<WikiPendingOpsCounter> pendingOps,
            ObjectProvider<WikiActiveFlag> activeFlag) {
        this.repo = repo;
        this.pendingIssuesLoader = pendingIssuesLoader;
        this.pendingOps = pendingOps;
        this.activeFlag = activeFlag;
    }

    /** KB 级统计：各类型页面计数、孤儿页、总链接数、最近更新与待处理任务数。 */
    public WikiStats getStats(long kbId) {
        Map<String, Long> counts = repo.countByType(kbId);
        long total = 0;
        for (Long c : counts.values()) {
            total += c;
        }
        long orphans = repo.countOrphans(kbId);
        // 统计总链接数
        List<WikiPage> pages = repo.listAll(kbId);
        long totalLinks = 0;
        for (WikiPage p : pages) {
            totalLinks += p.getOutLinks().size();
        }
        // 最近更新（前 10 条）
        WikiPageListRequest listReq = new WikiPageListRequest();
        listReq.setKnowledgeBaseId(kbId);
        listReq.setPage(1);
        listReq.setPageSize(10);
        listReq.setSortBy("updated_at");
        listReq.setSortOrder("desc");
        List<WikiPage> recentPages = repo.list(listReq).pages();
        long pendingTasks = 0;
        boolean isActive = false;
        WikiPendingOpsCounter pending = pendingOps.getIfAvailable();
        if (pending != null) {
            // 待处理的 wiki 摄取任务在 task_pending_ops 里，键为
            // (task_type="wiki:ingest", scope="knowledge_base", scope_id=kbID)。
            // 查询失败不致命（pendingTasks 保持 0）。
            try {
                pendingTasks = pending.pendingCount(WikiPendingOpsCounter.TASK_TYPE_WIKI_INGEST,
                        WikiPendingOpsCounter.SCOPE_KNOWLEDGE_BASE, IdCodec.format(kbId));
            } catch (RuntimeException e) {
                log.warn("wiki stats: pending count for KB {} failed", kbId, e);
            }
        }
        WikiActiveFlag flag = activeFlag.getIfAvailable();
        if (flag != null) {
            // "批次进行中"标志仍是 Redis 独有的短命信号（带 TTL 续期的进程锁）；
            // 它不承载持久状态，不值得迁移。
            try {
                isActive = flag.isActive(IdCodec.format(kbId));
            } catch (RuntimeException e) {
                log.warn("wiki stats: active flag for KB {} failed", kbId, e);
            }
        }
        long pendingIssueCount = 0;
        try {
            pendingIssueCount = pendingIssuesLoader.apply(kbId).size();
        } catch (RuntimeException e) {
            log.warn("wiki stats: list pending issues for KB {} failed", kbId, e);
        }
        WikiStats stats = new WikiStats();
        stats.setTotalPages(total);
        stats.setPagesByType(counts);
        stats.setTotalLinks(totalLinks);
        stats.setOrphanCount(orphans);
        stats.setRecentUpdates(recentPages);
        stats.setPendingTasks(pendingTasks);
        stats.setPendingIssues(pendingIssueCount);
        stats.setActive(isActive);
        return stats;
    }
}
