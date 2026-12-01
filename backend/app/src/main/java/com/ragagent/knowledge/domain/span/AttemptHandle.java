package com.ragagent.knowledge.domain.span;

/** 一次解析尝试的句柄：根 span 与 attempt 序号。 */
public record AttemptHandle(SpanRef root, int attempt) {
}
