package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.Passport;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 全局身份仓储。
 *
 * <h2>查询口径</h2>
 * <p>业务查询一律带 {@code deleted_at IS NULL}：实体不挂 {@code @TableLogic}，
 * 软删行不会自动消失，靠 SQL 显式过滤。{@link BaseMapper} 只用于按主键读写。</p>
 *
 * <p>SQL 在 {@code resources/mapper/customer/PassportMapper.xml}（D 类全局表，系统通道语义不变）。</p>
 */
@Mapper
public interface PassportMapper extends BaseMapper<Passport> {

    /** 按身份类型与标识查有效身份；不存在返回 {@code null}。 */
    Passport findActive(@Param("kind") String kind, @Param("identifier") String identifier);
}
