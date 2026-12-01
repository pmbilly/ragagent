package com.ragagent.knowledge.task.span;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * span 起始时间进程内缓存（duration 计算的唯一属主）。
 *
 * <p>四个生命周期协作者共用同一实例：begin 系列记 {@code record}，终态系列按 spanId
 * {@code take} 消费一次——保证 duration 不因协作者各自持有 map 而丢失或泄漏。</p>
 */
@Component
class SpanStartCache {

    private final Map<String, OffsetDateTime> starts = new ConcurrentHashMap<>();

    void record(String spanId, OffsetDateTime at) {
        starts.put(spanId, at);
    }

    OffsetDateTime take(String spanId) {
        return starts.remove(spanId);
    }
}
