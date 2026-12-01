package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 入库阶段依赖树：阶段依赖闭包与主链判定（纯计算，不访问仓储/线程/Spring）。
 */
final class IngestSpanTree {

    private static final Map<String, List<String>> STAGE_DEPENDENCIES = Map.of(
            KnowledgeProcessingSpan.STAGE_DOC_READER, List.of(),
            KnowledgeProcessingSpan.STAGE_CHUNKING,
            List.of(KnowledgeProcessingSpan.STAGE_DOC_READER),
            KnowledgeProcessingSpan.STAGE_EMBEDDING,
            List.of(KnowledgeProcessingSpan.STAGE_CHUNKING),
            KnowledgeProcessingSpan.STAGE_MULTIMODAL,
            List.of(KnowledgeProcessingSpan.STAGE_CHUNKING),
            KnowledgeProcessingSpan.STAGE_POST_PROCESS,
            List.of(KnowledgeProcessingSpan.STAGE_EMBEDDING,
                    KnowledgeProcessingSpan.STAGE_MULTIMODAL));

    private IngestSpanTree() {}

    /**
     * 反查 StageDependencies 的传递闭包
     * （哪些阶段的（直接/间接）上游是 {@code stage}）。
     */
    static List<String> stagesDependingOn(String stage) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<String> frontier = new ArrayList<>(List.of(stage));
        while (!frontier.isEmpty()) {
            List<String> next = new ArrayList<>();
            for (String candidate : KnowledgeProcessingSpan.ALL_STAGES) {
                if (seen.contains(candidate)) {
                    continue;
                }
                List<String> deps = STAGE_DEPENDENCIES.getOrDefault(candidate, List.of());
                for (String d : deps) {
                    if (frontier.contains(d)) {
                        seen.add(candidate);
                        out.add(candidate);
                        next.add(candidate);
                        break;
                    }
                }
            }
            frontier = next;
        }
        return out;
    }

    /** 5 个 canonical 阶段之一。 */
    static boolean isMainPipelineStage(String name) {
        return KnowledgeProcessingSpan.ALL_STAGES.contains(name);
    }
}
