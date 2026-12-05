package com.ragagent.customer.repository;

import com.ragagent.customer.domain.ImCustomerBinding;
import com.ragagent.customer.mapper.ImCustomerBindingMapper;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Repository;

/**
 * IM ↔ 客户绑定仓储门面：租户由 TenantLine/RLS 限定，本层只转发。
 */
@Repository
public class ImCustomerBindingRepository {

    private final ImCustomerBindingMapper mapper;

    public ImCustomerBindingRepository(ImCustomerBindingMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 (平台, openid) 查当前租户的有效绑定；不存在返回 {@code null}。 */
    public ImCustomerBinding findActive(String platform, String openid) {
        return mapper.findActive(platform, openid);
    }

    /** 插入绑定（唯一索引冲突由调用方按已绑定处理）。 */
    public int insert(ImCustomerBinding binding) {
        return mapper.insert(binding);
    }

    /** 解绑：只软删属于该客户的绑定。 */
    public int softDelete(Long customerId, String platform, String openid, OffsetDateTime now) {
        return mapper.softDelete(customerId, platform, openid, now);
    }
}
