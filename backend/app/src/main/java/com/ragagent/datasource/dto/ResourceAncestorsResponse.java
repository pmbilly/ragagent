package com.ragagent.datasource.dto;

import java.util.List;

/** 固定结构 {@code {"ancestors":[...]}}（null 归一成空数组）。 */
public record ResourceAncestorsResponse(List<String> ancestors) {

    public static ResourceAncestorsResponse of(List<String> ancestors) {
        return new ResourceAncestorsResponse(ancestors == null ? List.of() : ancestors);
    }
}
