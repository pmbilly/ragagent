package com.ragagent.retrieval.spi;

/** 租户配置的一个检索驱动引用（检索类型 + 引擎类型）。 */
public record RetrievalDriverRef(String retrieverType, String engineType) {
}
