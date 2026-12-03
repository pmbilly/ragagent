package com.ragagent.memory.repository;

import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.domain.scope.MemorySubjectMissingException;
import com.ragagent.memory.mapper.MemorySubjectMapper;

/**
 * 记忆主体行锁的单一入口：{@code SELECT ... FOR UPDATE} 并做缺失判定。
 *
 * <p>事务边界在 Service（{@code MemoryLockedOperations} 的公开方法）：本工具只发出
 * 带锁的原子 SQL。调用方在事务外直接调用时，锁随语句结束释放，语义退化为单次读——
 * 因此生产调用必须经事务 Service。</p>
 */
final class MemorySubjectLock {

    private MemorySubjectLock() {
    }

    /** 锁住本 scope 的主体行；不存在抛 {@link MemorySubjectMissingException}。 */
    static MemorySubject acquire(MemorySubjectMapper mapper, MemoryScope scope) {
        MemorySubject subject = mapper.selectByScopeForUpdate(scope.tenantId(), scope.subjectId());
        if (subject == null) {
            throw new MemorySubjectMissingException();
        }
        return subject;
    }
}
