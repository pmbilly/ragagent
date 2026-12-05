package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.ImCustomerBinding;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * IM ↔ 客户绑定存储（A 类租户表：SQL 不手写 tenant_id，TenantLine 注入 + RLS 兜底）。
 */
@Mapper
public interface ImCustomerBindingMapper extends BaseMapper<ImCustomerBinding> {

    /** 按 (租户, 平台, openid) 查有效绑定；不存在返回 {@code null}。 */
    ImCustomerBinding findActive(@Param("platform") String platform, @Param("openid") String openid);

    /** 解绑：只软删属于该客户的绑定。 */
    int softDelete(@Param("customerId") Long customerId, @Param("platform") String platform,
                   @Param("openid") String openid, @Param("now") OffsetDateTime now);
}
