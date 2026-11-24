package com.ragagent.memory.adapter;

import com.ragagent.customer.api.CustomerMemoryErasurePort;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.mapper.MemoryItemEmbeddingMapper;
import com.ragagent.memory.mapper.MemorySubjectMapper;
import com.ragagent.memory.repository.MemoryRepository;
import org.springframework.stereotype.Component;

/**
 * {@link CustomerMemoryErasurePort} 的实现：按 {@code customer:<id>} 主体清空记忆。
 *
 * <p>顺序是条目 → 主题 → 文档亲和度 → 主体行，任何一步失败都向上抛，由调用方决定是否继续删客户。</p>
 */
@Component
public class CustomerMemoryErasureAdapter implements CustomerMemoryErasurePort {

    private final MemoryRepository repository;
    private final MemorySubjectMapper subjectMapper;
    private final MemoryItemEmbeddingMapper embeddingMapper;

    public CustomerMemoryErasureAdapter(MemoryRepository repository, MemorySubjectMapper subjectMapper,
                                        MemoryItemEmbeddingMapper embeddingMapper) {
        this.repository = repository;
        this.subjectMapper = subjectMapper;
        this.embeddingMapper = embeddingMapper;
    }

    @Override
    public long eraseAll(long tenantId, String customerId) {
        MemoryScope scope = new MemoryScope(tenantId, TenantContext.PrincipalTypes.CUSTOMER + ":" + customerId);
        long deleted = repository.deleteAll(scope);
        embeddingMapper.deleteAllInScope(tenantId, scope.subjectId());
        repository.deleteAllTopics(scope);
        repository.deleteAllDocAffinity(scope);
        subjectMapper.deleteByScope(tenantId, scope.subjectId());
        return deleted;
    }
}
