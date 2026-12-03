package com.ragagent.knowledge.dto.faq;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/** FAQ 条目载荷（落库与跨任务传递共用）。 */
public record FaqEntryPayload(
        @Schema(type = "string") Long id,
        @NotBlank(message = "standardQuestion: must not be blank")
        String standardQuestion,
        List<String> similarQuestions,
        List<String> negativeQuestions,
        List<String> answers,
        String answerStrategy,
        long tagId,
        String tagName,
        Boolean enabled,
        Boolean recommended) {
}
