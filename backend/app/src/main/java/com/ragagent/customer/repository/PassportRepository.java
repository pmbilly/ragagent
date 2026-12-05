package com.ragagent.customer.repository;

import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.mapper.PassportMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 全局身份仓储门面（{@link PassportMapper} 的薄转发）：service 层不直连 mapper。
 */
@Repository
public class PassportRepository {

    private final PassportMapper mapper;

    public PassportRepository(PassportMapper mapper) {
        this.mapper = mapper;
    }

    /** 按身份类型与 legacy 标识查有效身份；不存在返回 {@code null}。 */
    @IgnoreTenant(purpose = "customer 身份按 (kind, identifier) 定位")
    public Passport findActive(String kind, String identifier) {
        return mapper.findActive(kind, identifier);
    }

    /** 尚未迁移 issuer 的 legacy 行（{@code issuer = ''}）。 */
    @IgnoreTenant(purpose = "legacy passport 标识迁移")
    public List<Passport> listLegacy(int limit) {
        return mapper.listLegacy(limit);
    }

    /** 回填 issuer。 */
    @IgnoreTenant(purpose = "legacy passport 回填 issuer")
    public int updateIssuer(Long id, String issuer, OffsetDateTime now) {
        return mapper.updateIssuer(id, issuer, now);
    }

    /** 平台级注销：软删身份。 */
    @IgnoreTenant(purpose = "平台级注销软删 passport")
    public int softDelete(Long id, OffsetDateTime now) {
        return mapper.softDelete(id, now);
    }

    /** 平台风控：启停护照。 */
    @IgnoreTenant(purpose = "平台风控启停 passport")
    public int updateStatus(Long id, String status, OffsetDateTime now) {
        return mapper.updateStatus(id, status, now);
    }

    /** 按主键读身份（{@code BaseMapper} 透传；含软删行，调用方自行判断）。 */
    @IgnoreTenant(purpose = "passport 按 id 定位")
    public Passport selectById(Long id) {
        return mapper.selectById(id);
    }

    /** 插入全局身份。 */
    @IgnoreTenant(purpose = "首次登录写 passport 身份")
    public int insert(Passport passport) {
        return mapper.insert(passport);
    }
}
