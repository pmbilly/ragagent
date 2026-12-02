package com.ragagent.knowledge.wiki.service.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** 统计读取的既有行为：空结果、recent 分页、pending/active/issue 失败降级。 */
class WikiPageStatsReaderTest {

    private static final long KB = 1L;

    private final WikiPageRepository repo = mock(WikiPageRepository.class);
    private final ObjectProvider<WikiPendingOpsCounter> pendingProvider = mock(ObjectProvider.class);
    private final ObjectProvider<WikiActiveFlag> activeProvider = mock(ObjectProvider.class);

    private WikiPageStatsReader reader(LongFunction<List<WikiPageIssue>> issues) {
        return new WikiPageStatsReader(repo, issues, pendingProvider, activeProvider);
    }

    @Test
    @DisplayName("空结果：计数/链接/最近/issue 均按默认值")
    void emptyStats() {
        when(repo.countByType(KB)).thenReturn(Map.of());
        when(repo.countOrphans(KB)).thenReturn(0L);
        when(repo.listAll(KB)).thenReturn(List.of());
        when(repo.list(any(WikiPageListRequest.class)))
                .thenReturn(new WikiPageRepository.PageList(List.of(), 0));

        WikiStats stats = reader(kbId -> List.of()).getStats(KB);

        assertThat(stats.getTotalPages()).isZero();
        assertThat(stats.getTotalLinks()).isZero();
        assertThat(stats.getOrphanCount()).isZero();
        assertThat(stats.getRecentUpdates()).isEmpty();
        assertThat(stats.getPendingTasks()).isZero();
        assertThat(stats.getPendingIssues()).isZero();
        assertThat(stats.isActive()).isFalse();
    }

    @Test
    @DisplayName("recent：按 updated_at desc、page=1/size=10 查询")
    void recentPagesUsePaginationRequest() {
        when(repo.countByType(KB)).thenReturn(Map.of("concept", 2L));
        when(repo.countOrphans(KB)).thenReturn(1L);
        WikiPage p = new WikiPage();
        p.setOutLinks(List.of("a", "b"));
        when(repo.listAll(KB)).thenReturn(List.of(p));
        when(repo.list(any(WikiPageListRequest.class)))
                .thenReturn(new WikiPageRepository.PageList(List.of(p), 1));

        WikiStats stats = reader(kbId -> List.of()).getStats(KB);

        assertThat(stats.getTotalPages()).isEqualTo(2);
        assertThat(stats.getTotalLinks()).isEqualTo(2);
        assertThat(stats.getOrphanCount()).isEqualTo(1);
        ArgumentCaptor<WikiPageListRequest> req = ArgumentCaptor.forClass(WikiPageListRequest.class);
        verify(repo).list(req.capture());
        assertThat(req.getValue().getPage()).isEqualTo(1);
        assertThat(req.getValue().getPageSize()).isEqualTo(10);
        assertThat(req.getValue().getSortBy()).isEqualTo("updated_at");
        assertThat(req.getValue().getSortOrder()).isEqualTo("desc");
    }

    @Test
    @DisplayName("pending 查询失败：计数保持 0")
    void pendingFailureIsBestEffort() {
        when(repo.countByType(KB)).thenReturn(Map.of());
        when(repo.listAll(KB)).thenReturn(List.of());
        when(repo.list(any(WikiPageListRequest.class)))
                .thenReturn(new WikiPageRepository.PageList(List.of(), 0));
        WikiPendingOpsCounter counter = mock(WikiPendingOpsCounter.class);
        when(counter.pendingCount(any(), any(), any())).thenThrow(new IllegalStateException("db down"));
        when(pendingProvider.getIfAvailable()).thenReturn(counter);

        WikiStats stats = reader(kbId -> List.of()).getStats(KB);

        assertThat(stats.getPendingTasks()).isZero();
    }

    @Test
    @DisplayName("active 查询失败：isActive 保持 false")
    void activeFailureIsBestEffort() {
        when(repo.countByType(KB)).thenReturn(Map.of());
        when(repo.listAll(KB)).thenReturn(List.of());
        when(repo.list(any(WikiPageListRequest.class)))
                .thenReturn(new WikiPageRepository.PageList(List.of(), 0));
        WikiActiveFlag flag = mock(WikiActiveFlag.class);
        when(flag.isActive(IdCodec.format(KB))).thenThrow(new IllegalStateException("redis down"));
        when(activeProvider.getIfAvailable()).thenReturn(flag);

        WikiStats stats = reader(kbId -> List.of()).getStats(KB);

        assertThat(stats.isActive()).isFalse();
    }

    @Test
    @DisplayName("pendingIssues：成功取列表大小，失败降级 0")
    void pendingIssuesCountAndFailure() {
        when(repo.countByType(KB)).thenReturn(Map.of());
        when(repo.listAll(KB)).thenReturn(List.of());
        when(repo.list(any(WikiPageListRequest.class)))
                .thenReturn(new WikiPageRepository.PageList(List.of(), 0));

        WikiStats ok = reader(kbId -> List.of(new WikiPageIssue(), new WikiPageIssue()))
                .getStats(KB);
        assertThat(ok.getPendingIssues()).isEqualTo(2);

        WikiStats failed = reader(kbId -> {
            throw new IllegalStateException("db down");
        }).getStats(KB);
        assertThat(failed.getPendingIssues()).isZero();
    }
}
