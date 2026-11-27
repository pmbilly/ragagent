package com.ragagent.knowledge.dto.doc;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import java.util.List;

public record MoveKnowledgeRequest(
        @NotEmpty(message = "knowledgeIds: must not be blank")
        List<String> knowledgeIds,
        @NotBlank(message = "source_kbId: must not be blank")
        String sourceKbId,
        @NotBlank(message = "target_kbId: must not be blank")
        String targetKbId,
        @NotBlank(message = "mode: must not be blank")
        @Pattern(regexp = "reuse_vectors|reparse", message = "mode: must be reuse_vectors or reparse")
        String mode) {
}
