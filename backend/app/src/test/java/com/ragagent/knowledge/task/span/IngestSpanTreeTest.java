package com.ragagent.knowledge.task.span;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 阶段依赖闭包：失败阶段的（直接/间接）下游必须全部命中，上游不得被牵连。 */
class IngestSpanTreeTest {

    @Test
    @DisplayName("chunking 失败 → embedding / multimodal / post_process 全在闭包内")
    void chunkingClosureCoversAllDownstreamStages() {
        assertThat(IngestSpanTree.stagesDependingOn(KnowledgeProcessingSpan.STAGE_CHUNKING))
                .containsExactlyInAnyOrder(
                        KnowledgeProcessingSpan.STAGE_EMBEDDING,
                        KnowledgeProcessingSpan.STAGE_MULTIMODAL,
                        KnowledgeProcessingSpan.STAGE_POST_PROCESS);
    }

    @Test
    @DisplayName("doc_reader 失败 → 全链下游；末端阶段无下游")
    void rootStageClosureAndLeafStage() {
        assertThat(IngestSpanTree.stagesDependingOn(KnowledgeProcessingSpan.STAGE_DOC_READER))
                .containsExactlyInAnyOrder(
                        KnowledgeProcessingSpan.STAGE_CHUNKING,
                        KnowledgeProcessingSpan.STAGE_EMBEDDING,
                        KnowledgeProcessingSpan.STAGE_MULTIMODAL,
                        KnowledgeProcessingSpan.STAGE_POST_PROCESS);
        assertThat(IngestSpanTree.stagesDependingOn(KnowledgeProcessingSpan.STAGE_POST_PROCESS))
                .isEmpty();
    }

    @Test
    @DisplayName("主链阶段判定只认 5 个 canonical 名")
    void mainPipelineStageDetection() {
        assertThat(IngestSpanTree.isMainPipelineStage(KnowledgeProcessingSpan.STAGE_EMBEDDING)).isTrue();
        assertThat(IngestSpanTree.isMainPipelineStage("postprocess.wiki")).isFalse();
    }
}
