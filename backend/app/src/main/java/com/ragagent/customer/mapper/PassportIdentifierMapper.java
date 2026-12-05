package com.ragagent.customer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.customer.domain.PassportIdentifier;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 全局身份标识仓储。
 *
 * <p>D 类全局表：所有查询/写入都走客户域系统通道（{@code @IgnoreTenant}），
 * 业务查询显式 {@code deleted_at IS NULL}；{@link BaseMapper} 只用于按主键读写。</p>
 *
 * <p>SQL 在 {@code resources/mapper/customer/PassportIdentifierMapper.xml}。</p>
 */
@Mapper
public interface PassportIdentifierMapper extends BaseMapper<PassportIdentifier> {

    /** 按 (issuer, kind, country_code, hash) 查有效标识；不存在返回 {@code null}。 */
    PassportIdentifier findActive(@Param("issuer") String issuer, @Param("kind") String kind,
                                  @Param("countryCode") String countryCode,
                                  @Param("identifierHash") String identifierHash);

    /** 按同一查找键读**已软删**的标识（幂等注销：已删标识 → 200 alreadyDeleted）。 */
    PassportIdentifier findDeleted(@Param("issuer") String issuer, @Param("kind") String kind,
                                   @Param("countryCode") String countryCode,
                                   @Param("identifierHash") String identifierHash);

    /** 某个 passport 名下全部有效标识（平台注销记录取主标识用）。 */
    List<PassportIdentifier> listActiveByPassport(@Param("passportId") Long passportId);

    /** 按哈希列举全部 issuer 下的标识（平台风控查询，最多 limit 行）。 */
    List<PassportIdentifier> listActiveByHash(@Param("identifierHash") String identifierHash,
                                              @Param("limit") int limit);

    /** 软删某个 passport 的全部标识（平台级注销）。 */
    int softDeleteByPassport(@Param("passportId") Long passportId,
                             @Param("now") OffsetDateTime now);
}
