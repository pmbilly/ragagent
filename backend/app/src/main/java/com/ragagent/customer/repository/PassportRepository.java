package com.ragagent.customer.repository;

import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.mapper.PassportMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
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

    /** 按身份类型与标识查有效身份；不存在返回 {@code null}。 */
    @IgnoreTenant(purpose = "customer 身份按 (kind, identifier) 定位")
    public Passport findActive(String kind, String identifier) {
        return mapper.findActive(kind, identifier);
    }

    /** 按主键读身份（{@code BaseMapper} 透传；含软删行，调用方自行判断）。 */
    @IgnoreTenant(purpose = "passport 按 id 定位")
    public Passport selectById(String id) {
        return mapper.selectById(id);
    }

    /** 插入全局身份。 */
    @IgnoreTenant(purpose = "首次登录写 passport 身份")
    public int insert(Passport passport) {
        return mapper.insert(passport);
    }
}
