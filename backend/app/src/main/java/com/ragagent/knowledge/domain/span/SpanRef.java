package com.ragagent.knowledge.domain.span;

import java.time.OffsetDateTime;

/** 一个处理进度 span 的内存句柄（公共字段，直接读写）。 */
public final class SpanRef {
    public String knowledgeId = "";
    public long tenantId;
    public int attempt;
    public String spanId = "";
    public String parentSpanId = "";
    public String name = "";
    public String kind = "";
    public String status = "";
    public OffsetDateTime startedAt;
}
