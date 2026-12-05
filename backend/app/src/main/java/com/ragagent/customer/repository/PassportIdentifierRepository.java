package com.ragagent.customer.repository;

import com.ragagent.customer.domain.PassportIdentifier;
import com.ragagent.customer.mapper.PassportIdentifierMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 全局身份标识仓储门面（{@link PassportIdentifierMapper} 的薄转发）：service 层不直连 mapper。
 *
 * <p>D 类全局表：每个公开方法都标注 {@link IgnoreTenant}（数据库 system 作用域），
 * 因此调用方不需要先准备租户上下文。</p>
 */
@Repository
public class PassportIdentifierRepository {

    private final PassportIdentifierMapper mapper;

    public PassportIdentifierRepository(PassportIdentifierMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 (issuer, kind, country_code, hash) 查有效标识；不存在返回 {@code null}。 */
    @IgnoreTenant(purpose = "passport 标识按 HMAC 查找键定位")
    public PassportIdentifier findActive(String issuer, String kind, String countryCode,
                                         String identifierHash) {
        return mapper.findActive(issuer, kind, countryCode, identifierHash);
    }

    /** 已软删标识的墓碑查询（幂等注销用）。 */
    @IgnoreTenant(purpose = "平台注销幂等：已删标识回 alreadyDeleted")
    public PassportIdentifier findDeleted(String issuer, String kind, String countryCode,
                                          String identifierHash) {
        return mapper.findDeleted(issuer, kind, countryCode, identifierHash);
    }

    /** 某个 passport 名下的有效标识。 */
    @IgnoreTenant(purpose = "passport 标识按主身份列举")
    public List<PassportIdentifier> listActiveByPassport(Long passportId) {
        return mapper.listActiveByPassport(passportId);
    }

    /** 按哈希列举全部 issuer 下的标识（平台风控查询）。 */
    @IgnoreTenant(purpose = "平台风控按标识哈希查护照")
    public List<PassportIdentifier> listActiveByHash(String identifierHash, int limit) {
        return mapper.listActiveByHash(identifierHash, limit);
    }

    /** 插入标识（唯一索引冲突由调用方按幂等处理）。 */
    @IgnoreTenant(purpose = "首次登录/迁移写 passport 标识")
    public int insert(PassportIdentifier identifier) {
        return mapper.insert(identifier);
    }

    /** 平台级注销：软删某个 passport 的全部标识。 */
    @IgnoreTenant(purpose = "平台级注销软删 passport 标识")
    public int softDeleteByPassport(Long passportId, OffsetDateTime now) {
        return mapper.softDeleteByPassport(passportId, now);
    }
}
