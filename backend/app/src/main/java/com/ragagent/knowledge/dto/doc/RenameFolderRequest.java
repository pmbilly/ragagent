package com.ragagent.knowledge.dto.doc;

import jakarta.validation.constraints.NotBlank;

public record RenameFolderRequest(
        @NotBlank(message = "from: must not be blank")
        String from,
        @NotBlank(message = "to: must not be blank")
        String to) {
}
