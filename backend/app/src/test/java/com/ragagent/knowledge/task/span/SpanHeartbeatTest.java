package com.ragagent.knowledge.task.span;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 心跳只对 root/stage 推进 knowledge.updated_at，失败不阻断处理。 */
class SpanHeartbeatTest {

    private KnowledgeRepository knowledgeRepository;
    private SpanHeartbeat heartbeat;

    @BeforeEach
    void setUp() {
        knowledgeRepository = mock(KnowledgeRepository.class);
        heartbeat = new SpanHeartbeat(knowledgeRepository);
    }

    @Test
    @DisplayName("root/stage 推进 updated_at")
    void rootAndStageTouchKnowledgeRow() {
        heartbeat.touch(1001L, KnowledgeProcessingSpan.KIND_ROOT);
        heartbeat.touch(1001L, KnowledgeProcessingSpan.KIND_STAGE);

        verify(knowledgeRepository, org.mockito.Mockito.times(2))
                .touchUpdatedAt(eq(1001L), any(OffsetDateTime.class));
    }

    @Test
    @DisplayName("subspan/generation 不推进（fan-out 子 span 靠 spans 表自身观察）")
    void subSpansDoNotTouchKnowledgeRow() {
        heartbeat.touch(1001L, KnowledgeProcessingSpan.KIND_SUB_SPAN);
        heartbeat.touch(1001L, KnowledgeProcessingSpan.KIND_GENERATION);

        verifyNoInteractions(knowledgeRepository);
    }

    @Test
    @DisplayName("心跳更新失败只告警，不向处理链抛错")
    void heartbeatFailureIsSwallowed() {
        when(knowledgeRepository.touchUpdatedAt(anyLong(), any()))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> heartbeat.touch(1001L, KnowledgeProcessingSpan.KIND_ROOT))
                .doesNotThrowAnyException();
    }
}
