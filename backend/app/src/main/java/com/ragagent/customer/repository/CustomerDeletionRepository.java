package com.ragagent.customer.repository;

import com.ragagent.customer.domain.CustomerDeletion;
import com.ragagent.customer.mapper.CustomerDeletionMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import org.springframework.stereotype.Repository;

/**
 * 注销留痕仓储门面（{@link CustomerDeletionMapper} 的薄转发）。
 *
 * <p>写入一律走数据库 system 作用域：平台级行 {@code tenant_id=0} 必须绕过租户 RLS，
 * 租户级行自带正确的 {@code tenant_id}，在同一通道下语义不受影响。</p>
 */
@Repository
public class CustomerDeletionRepository {

    private final CustomerDeletionMapper mapper;

    public CustomerDeletionRepository(CustomerDeletionMapper mapper) {
        this.mapper = mapper;
    }

    /** 追加一条注销留痕。 */
    @IgnoreTenant(purpose = "注销留痕：平台级 tenant_id=0 需系统通道写入")
    public int insert(CustomerDeletion deletion) {
        return mapper.insert(deletion);
    }
}
