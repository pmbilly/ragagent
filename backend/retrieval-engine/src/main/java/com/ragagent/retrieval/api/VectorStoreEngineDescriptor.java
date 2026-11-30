package com.ragagent.retrieval.api;

import java.util.List;

/**
 * 一种已启用检索引擎的**控制面描述**：类型值、显示名与连接/索引字段。
 *
 * <p>唯一权威来源是 {@code EngineDescriptorCatalog}（retrieval-engine 内部），
 * 由 {@link VectorStoreCatalogApi} 暴露给 app 的控制面映射；前端下拉不再硬编码类型清单。</p>
 */
public record VectorStoreEngineDescriptor(
        String type,
        String displayName,
        List<VectorStoreFieldDescriptor> connectionFields,
        List<VectorStoreFieldDescriptor> indexFields) {

    public VectorStoreEngineDescriptor {
        connectionFields = connectionFields == null ? List.of() : List.copyOf(connectionFields);
        indexFields = indexFields == null ? List.of() : List.copyOf(indexFields);
    }
}
