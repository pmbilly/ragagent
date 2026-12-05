package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.ImBindingCode;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * IM 绑定码存储（A 类租户表：SQL 不手写 tenant_id，TenantLine 注入 + RLS 兜底）。
 */
@Mapper
public interface ImBindingCodeMapper extends BaseMapper<ImBindingCode> {

    /** 按 HMAC 查绑定码（租户由 TenantLine 限定；跨租户同码查询为空）。 */
    ImBindingCode findByHash(@Param("codeHash") String codeHash);

    /** 消费绑定码：只有未使用（{@code used_at IS NULL}）的行会被置位，返回 1 = 本次消费成功。 */
    int markUsed(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** 作废某客户全部未使用的绑定码（签发新码时调用）。 */
    int expireUnused(@Param("customerId") Long customerId, @Param("now") OffsetDateTime now);
}
