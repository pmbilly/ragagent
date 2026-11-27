package com.ragagent.knowledge.dto.faq;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;

/** FAQ 批量 upsert 载荷：条目 + 模式 + 目标文档/任务 + dryRun。 */
public record FaqBatchUpsertPayload(
        @NotNull(message = "entries: must not be blank")
        List<FaqEntryPayload> entries,
        @NotBlank(message = "mode: must be append or replace")
        @Pattern(regexp = "append|replace", message = "mode: must be append or replace")
        String mode,
        String knowledgeId,
        String taskId,
        boolean dryRun) {
}
