package com.ragagent.knowledge.dto.faq;

import jakarta.validation.constraints.NotBlank;
import java.util.List;

public record FaqSearchRequest(
        @NotBlank(message = "queryText: must not be blank")
        String queryText,
        double vectorThreshold,
        int matchCount,
        List<Long> firstPriorityTagIds,
        List<Long> secondPriorityTagIds,
        boolean onlyRecommended) {
}
