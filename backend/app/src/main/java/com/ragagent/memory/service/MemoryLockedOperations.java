package com.ragagent.memory.service;

import com.ragagent.memory.api.MemoryMessageCursor;
import com.ragagent.memory.domain.extraction.MemoryExtractionBatch;
import com.ragagent.memory.domain.extraction.MemoryExtractionFailure;
import com.ragagent.memory.domain.extraction.MemoryExtractionSession;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.item.MemoryItemEmbedding;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.repository.MemoryRepository;
import java.time.Duration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 记忆"锁 → 多次读写 → 提交"用例的事务边界。
 *
 * <p>Repository/Store 只提供带锁原子 SQL；事务在 Service 公开方法上，方法返回即提交
 * （异常即整体回滚）。每次调用只包围一个原 {@code withSubject} 回调的跨度——
 * 外部调用（Embedding/LLM/向量库）在事务外，由各业务 Service 在提交后自行编排。</p>
 */
@Service
public class MemoryLockedOperations {

    private final MemoryRepository repository;

    public MemoryLockedOperations(MemoryRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void updateItemContent(MemoryScope scope, Long id, String content,
            String normalizedKey, int importance) {
        repository.updateItemContent(scope, id, content, normalizedKey, importance);
    }

    @Transactional
    public void supersedeItem(MemoryScope scope, Long id, Long supersededBy) {
        repository.supersedeItem(scope, id, supersededBy);
    }

    @Transactional
    public void deleteItem(MemoryScope scope, Long id) {
        repository.deleteItem(scope, id);
    }

    @Transactional
    public void saveItem(MemoryScope scope, MemoryItem item, Long replacesId) {
        repository.saveItem(scope, item, replacesId);
    }

    @Transactional
    public void confirmPendingItem(MemoryScope scope, Long id) {
        repository.confirmPendingItem(scope, id);
    }

    @Transactional
    public void upsertItemEmbedding(MemoryScope scope, MemoryItemEmbedding embedding) {
        repository.upsertItemEmbedding(scope, embedding);
    }

    @Transactional
    public MemoryRepository.EnqueueResult enqueuePendingSession(MemoryScope scope, Long sessionId,
            Duration timeout) {
        return repository.enqueuePendingSession(scope, sessionId, timeout);
    }

    @Transactional
    public MemoryExtractionBatch claimPendingSessions(MemoryScope scope, Long fallbackSession,
            String leaseId, Duration ttl) {
        return repository.claimPendingSessions(scope, fallbackSession, leaseId, ttl);
    }

    @Transactional
    public void checkpointExtraction(MemoryScope scope, String leaseId,
            MemoryExtractionSession session, MemoryMessageCursor cursor, boolean drained) {
        repository.checkpointExtraction(scope, leaseId, session, cursor, drained);
    }

    @Transactional
    public boolean recordExtractionFailure(MemoryScope scope, String leaseId,
            MemoryExtractionFailure failure) {
        return repository.recordExtractionFailure(scope, leaseId, failure);
    }

    @Transactional
    public void finishExtraction(MemoryScope scope, String leaseId) {
        repository.finishExtraction(scope, leaseId);
    }

    @Transactional
    public void releaseExtractionSlot(MemoryScope scope, String leaseId) {
        repository.releaseExtractionSlot(scope, leaseId);
    }
}
