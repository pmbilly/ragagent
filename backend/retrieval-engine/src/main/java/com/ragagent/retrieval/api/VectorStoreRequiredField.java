package com.ragagent.retrieval.api;

import java.util.function.Predicate;

/**
 * 控制面必填规则：{@code satisfied} 为 false 时按 {@code field}/{@code engine} 报 400。
 *
 * <p>条件写成谓词是为了表达
 * "addr 或 use_default_connection 二选一"这类组合约束。</p>
 */
public record VectorStoreRequiredField(String field, String engine, Predicate<ConnectionConfig> satisfied) {
}
