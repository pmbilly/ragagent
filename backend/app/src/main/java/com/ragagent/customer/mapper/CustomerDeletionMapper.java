package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.CustomerDeletion;
import org.apache.ibatis.annotations.Mapper;

/**
 * 注销留痕存储。
 *
 * <p>A 类租户表（{@code tenant_id} + RLS）：租户级行在租户作用域写，平台级行
 * {@code tenant_id=0} 由系统通道写。只追加不修改，无软删列。</p>
 */
@Mapper
public interface CustomerDeletionMapper extends BaseMapper<CustomerDeletion> {
}
