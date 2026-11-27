package com.ragagent.knowledge.dto.doc;

import jakarta.validation.constraints.NotBlank;

public record CreateManualRequest(
        @NotBlank(message = "title: must not be blank")
        String title,
        String content,
        String status,
        String channel) {
}
