package com.ragagent.session.qa.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code SessionQaResolution.buildSearchTargets} 的契约测试。
 *
 * <p>只钉**不变量**与空入参行为——方法 673 行、内部深嵌套，先锁住"外部可观察的最低保证"，
 * 再逐步按 4 个分支面加密断言。**未知 KB 路径暂不钉**：mock 未打桩时得 NPE（mock 假象），要钉需先给 service 的 KB 查询打桩。上游链路已由
 * {@code SessionKnowledgeQaKbScopeTest} / {@code SessionKnowledgeQaServiceAgentModeTest} 覆盖。</p>
 */
class SessionQaResolutionSearchTargetsTest {

    private SessionQaResolution newResolution() {
        // WP5 后解析协作者只依赖端口，不再接收整个宿主
        return new SessionQaResolution(mock(com.ragagent.modelruntime.spi.ModelCatalogReader.class),
                mock(KnowledgeEntryReadPort.class), mock(KnowledgeBaseReadPort.class));
    }

    @Test
    void emptyInputsReturnEmptyList() {
        SessionQaResolution r = newResolution();
        List<SessionKnowledgeQaService.SearchTargetView> targets =
                r.buildSearchTargets(1L, List.of(), List.of(), List.of());
        assertThat(targets).isNotNull().isEmpty();
    }

    @Test
    void knowledgeIdsWithoutKbsStillReturnsList() {
        SessionQaResolution r = newResolution();
        List<SessionKnowledgeQaService.SearchTargetView> targets =
                r.buildSearchTargets(1L, List.of(), List.of("k1", "k2"), List.of());
        assertThat(targets).isNotNull();
    }

}
