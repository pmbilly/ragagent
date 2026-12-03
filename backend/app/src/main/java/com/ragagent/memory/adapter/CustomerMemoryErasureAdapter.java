package com.ragagent.memory.adapter;

import com.ragagent.customer.api.CustomerMemoryErasurePort;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.repository.MemoryRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link CustomerMemoryErasurePort} 的实现：按 {@code customer:<id>} 主体清空记忆。
 *
 * <p>顺序是条目 → 向量 → 主题 → 文档亲和度 → 主体行，任何一步失败都由同一个事务回滚，
 * 由调用方决定是否继续删客户。所有表访问经 {@link MemoryRepository}，本适配器不持 Mapper。</p>
 */
@Component
public class CustomerMemoryErasureAdapter implements CustomerMemoryErasurePort {

    private final MemoryRepository repository;

    public CustomerMemoryErasureAdapter(MemoryRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public long eraseAll(long tenantId, String customerId) {
        // 显式 scope 不是 TenantContext 的替代品：上下文指向别的租户时，
        // TenantLine 会追加 tenant_id = 上下文，导致删除全部静默不中。
        Long current = TenantContext.currentTenantId();
        if (current != null && current > 0 && current != tenantId) {
            throw new IllegalStateException(
                    "customer memory erasure tenant mismatch: context=" + current
                            + " target=" + tenantId);
        }
        MemoryScope scope = new MemoryScope(tenantId, TenantContext.PrincipalTypes.CUSTOMER + ":" + customerId);
        long deleted = repository.deleteAll(scope);
        repository.deleteEmbeddings(scope);
        repository.deleteAllTopics(scope);
        repository.deleteAllDocAffinity(scope);
        repository.deleteSubject(scope);
        return deleted;
    }
}
