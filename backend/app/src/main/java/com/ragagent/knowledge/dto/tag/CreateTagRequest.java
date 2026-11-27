package com.ragagent.knowledge.dto.tag;

import jakarta.validation.constraints.NotBlank;

public record CreateTagRequest(
        @NotBlank(message = "name: must not be blank")
        String name,
        String color,
        Integer sortOrder) {
}
