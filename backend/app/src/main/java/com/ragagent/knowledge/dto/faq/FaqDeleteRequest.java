package com.ragagent.knowledge.dto.faq;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;

public record FaqDeleteRequest(
        @NotEmpty(message = "ids: must not be blank")
        List<Long> ids) {
}
