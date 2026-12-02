package com.ragagent.knowledge.task.queue;

import com.ragagent.knowledge.domain.ChunkExtractConsumer;
import com.ragagent.knowledge.domain.ExtractChunkPayload;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@link ChunkExtractTaskQueue} 的 <b>Redis</b> 实现（跨实例共享任务表）。
 *
 * <p>{@code knowledge.redis-enabled=true} 时由 {@code KnowledgeRedisWiring}
 * 装配（{@code @Primary} 覆盖 {@link InProcessChunkExtractTaskQueue}）。
 * 语义细则与取舍见 {@link AbstractRedisKnowledgeTaskQueue}。</p>
 */
public class RedisChunkExtractTaskQueue extends AbstractRedisKnowledgeTaskQueue
        implements ChunkExtractTaskQueue {

    private static final String KEY_PREFIX = "knowledge:task:chunk";

    private final ChunkExtractConsumer service;

    public RedisChunkExtractTaskQueue(StringRedisTemplate template, ChunkExtractConsumer service) {
        super(template, KEY_PREFIX);
        this.service = service;
    }

    @Override
    public void enqueue(ExtractChunkPayload payload) {
        try {
            submit(payload.toJson());
        } catch (RuntimeException e) {
            // 投递失败必须上抛，让 fan-out 释放该分块占用的 finalizing 槽
            throw new IllegalStateException("chunk extract queue submit failed: " + e.getMessage(), e);
        }
    }

    @Override
    void execute(String body, boolean finalAttempt) {
        service.handleJson(body, finalAttempt);
    }

    @Override
    String taskName() {
        return "chunk extract";
    }
}
