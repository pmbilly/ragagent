package com.ragagent.customer.repository;

import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.mapper.CustomerMapper;
import com.ragagent.framework.persistence.IgnoreTenant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 客户档案仓储门面（{@link CustomerMapper} 的薄转发）：service 层不直连 mapper。
 *
 * <p>租户限定与软删过滤都在 mapper 的 SQL 里，本层只做转发。</p>
 */
@Repository
public class CustomerRepository {

    private final CustomerMapper mapper;

    public CustomerRepository(CustomerMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 (租户, 身份) 查有效客户档案；不存在返回 {@code null}。 */
    public Customer findActive(Long tenantId, Long passportId) {
        return mapper.findActive(tenantId, passportId);
    }

    /** 按主键查有效客户（带租户限定）。 */
    public Customer findActiveById(Long tenantId, Long id) {
        return mapper.findActiveById(tenantId, id);
    }

    /** 跨租户列举某个 passport 名下的有效客户（系统通道）。 */
    @IgnoreTenant(purpose = "平台级注销列举自然人在全部租户的客户档案")
    public List<Customer> listActiveByPassport(Long passportId) {
        return mapper.listActiveByPassport(passportId);
    }

    /** 管理面分页：状态为空表示不过滤，最近创建在前。 */
    public List<Customer> listPaged(Long tenantId, String status, int limit, int offset) {
        return mapper.listPaged(tenantId, status, limit, offset);
    }

    /** 管理面分页总数。 */
    public long countPaged(Long tenantId, String status) {
        return mapper.countPaged(tenantId, status);
    }

    /** 启停：只在未软删的行上生效。 */
    public int updateStatus(Long tenantId, Long id, String status, OffsetDateTime now) {
        return mapper.updateStatus(tenantId, id, status, now);
    }

    /** 改展示名与配额。 */
    public int updateProfile(Long tenantId, Long id, String displayName, OffsetDateTime now) {
        return mapper.updateProfile(tenantId, id, displayName, now);
    }

    /** 软删客户（管理面删除；记忆由记忆域端口另行擦除）。 */
    public int softDelete(Long tenantId, Long id, OffsetDateTime now) {
        return mapper.softDelete(tenantId, id, now);
    }

    /** 插入客户档案。 */
    public int insert(Customer customer) {
        return mapper.insert(customer);
    }
}
