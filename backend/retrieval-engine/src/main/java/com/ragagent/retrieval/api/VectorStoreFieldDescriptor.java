package com.ragagent.retrieval.api;

import java.util.List;

/**
 * 控制面单个配置字段的描述（连接字段或索引字段）。
 *
 * <p>{@code type} 取 {@code string} / {@code number} / {@code boolean}；
 * {@code defaultValue} 允许为 null（表示无缺省值，前端不预填）。</p>
 */
public record VectorStoreFieldDescriptor(
        String name,
        String type,
        boolean required,
        boolean sensitive,
        Object defaultValue,
        String description,
        boolean immutable,
        Double min,
        Double max,
        List<String> enumValues) {

    public VectorStoreFieldDescriptor {
        enumValues = enumValues == null ? null : List.copyOf(enumValues);
    }
}
