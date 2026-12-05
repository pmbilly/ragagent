package com.ragagent.customer.repository;

import com.ragagent.customer.domain.ImBindingCode;
import com.ragagent.customer.mapper.ImBindingCodeMapper;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Repository;

/**
 * IM 绑定码仓储门面：租户由 TenantLine/RLS 限定，本层只转发。
 */
@Repository
public class ImBindingCodeRepository {

    private final ImBindingCodeMapper mapper;

    public ImBindingCodeRepository(ImBindingCodeMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 HMAC 查绑定码（跨租户同码不可见）。 */
    public ImBindingCode findByHash(String codeHash) {
        return mapper.findByHash(codeHash);
    }

    /** 插入绑定码。 */
    public int insert(ImBindingCode code) {
        return mapper.insert(code);
    }

    /** 消费绑定码；返回 1 = 本次消费成功。 */
    public int markUsed(Long id, OffsetDateTime now) {
        return mapper.markUsed(id, now);
    }

    /** 作废该客户未使用的旧码。 */
    public int expireUnused(Long customerId, OffsetDateTime now) {
        return mapper.expireUnused(customerId, now);
    }
}
