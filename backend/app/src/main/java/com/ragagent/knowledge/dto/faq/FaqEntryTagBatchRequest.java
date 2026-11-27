package com.ragagent.knowledge.dto.faq;

import jakarta.validation.constraints.NotEmpty;
import java.util.Map;

public record FaqEntryTagBatchRequest(
        @NotEmpty(message = "updates: must not be blank")
        Map<Long, Long> updates) {
}
