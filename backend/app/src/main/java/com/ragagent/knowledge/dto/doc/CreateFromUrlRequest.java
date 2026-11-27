package com.ragagent.knowledge.dto.doc;

import jakarta.validation.constraints.NotBlank;

public record CreateFromUrlRequest(
        @NotBlank(message = "url: must not be blank")
        String url,
        String fileName,
        String fileType,
        String title,
        String channel) {
}
