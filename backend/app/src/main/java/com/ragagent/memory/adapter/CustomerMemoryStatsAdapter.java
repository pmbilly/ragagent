package com.ragagent.memory.adapter;

import com.ragagent.customer.api.CustomerMemoryStatsPort;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.repository.MemoryRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link CustomerMemoryStatsPort} 的实现：按 {@code customer:<id>} 主体取 {@code item_count}。
 *
 * <p>逐条查而不是批量 IN：管理面列表每页最多 100 行、调用频率低，且主体查询走
 * {@code (tenant_id, subject_id)} 唯一索引；批量 IN 的收益抵不过多写一条动态 SQL 与类型映射。
 * 表访问经 {@link MemoryRepository#getSubject}，本适配器不持 Mapper。</p>
 */
@Component
public class CustomerMemoryStatsAdapter implements CustomerMemoryStatsPort {

    private final MemoryRepository repository;

    public CustomerMemoryStatsAdapter(MemoryRepository repository) {
        this.repository = repository;
    }

    @Override
    public Map<String, Integer> itemCounts(long tenantId, List<String> customerIds) {
        Map<String, Integer> counts = new HashMap<>();
        if (customerIds == null || customerIds.isEmpty()) {
            return counts;
        }
        for (String customerId : customerIds) {
            MemorySubject subject = repository.getSubject(new MemoryScope(tenantId,
                    TenantContext.PrincipalTypes.CUSTOMER + ":" + customerId));
            if (subject != null) {
                counts.put(customerId, subject.getItemCount());
            }
        }
        return counts;
    }
}
