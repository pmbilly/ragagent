package com.ragagent.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import java.util.List;

public record BatchDeleteRequest(
        @NotBlank(message = "kbId: must not be blank")
        String kbId,
        List<String> ids) {
}
