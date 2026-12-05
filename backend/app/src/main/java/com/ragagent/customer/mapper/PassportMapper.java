package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.Passport;
import java.time.OffsetDateTime;
import java.util.List;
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

    /** 按身份类型与 legacy 标识查有效身份；不存在返回 {@code null}。 */
    Passport findActive(@Param("kind") String kind, @Param("identifier") String identifier);

    /** 尚未迁移 issuer 的 legacy 行（{@code issuer = ''}），按 id 升序取一批。 */
    List<Passport> listLegacy(@Param("limit") int limit);

    /** 回填 issuer（legacy 迁移与首次查中后写回共用）。 */
    int updateIssuer(@Param("id") Long id, @Param("issuer") String issuer,
                     @Param("now") OffsetDateTime now);

    /** 平台级注销：软删身份。 */
    int softDelete(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /** 平台风控：启停护照（active/disabled）。 */
    int updateStatus(@Param("id") Long id, @Param("status") String status,
                     @Param("now") OffsetDateTime now);
}
