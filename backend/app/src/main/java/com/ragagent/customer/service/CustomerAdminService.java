package com.ragagent.customer.service;

import com.ragagent.customer.api.CustomerMemoryErasurePort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.mapper.CustomerMapper;
import com.ragagent.customer.mapper.PassportMapper;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 客户管理面：列表、详情、启停与配额。
 *
 * <h2>只到账号维度</h2>
 * <p>这里刻意不提供任何记忆读取：客户的历史对话与记忆归客户自己，宿主只能管账号与配额
 * （隔离由 `check-customer-memory-isolation.py` 的 M1/M3 守着）。</p>
 *
 * <h2>标识脱敏</h2>
 * <p>列表与详情只回显 passport 标识的尾部 4 位：管理面不需要看到完整标识就能区分账号。</p>
 */
@Service
public class CustomerAdminService {

    /** 单页上限，避免管理面一次拉全量。 */
    static final int MAX_PAGE_SIZE = 100;

    private final CustomerMapper customerMapper;
    private final PassportMapper passportMapper;
    private final CustomerMemoryErasurePort memoryErasurePort;

    public CustomerAdminService(CustomerMapper customerMapper, PassportMapper passportMapper,
                                CustomerMemoryErasurePort memoryErasurePort) {
        this.customerMapper = customerMapper;
        this.passportMapper = passportMapper;
        this.memoryErasurePort = memoryErasurePort;
    }

    /** 分页结果。 */
    public record CustomerPage(List<CustomerRow> items, long total, int page, int size) {
    }

    /** 列表/详情行：敏感标识已脱敏。 */
    public record CustomerRow(String id, String displayName, String status, String identifierMasked,
                              String quota, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /** 分页查询：{@code status} 为空表示不过滤。 */
    public CustomerPage list(long tenantId, String status, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        long total = customerMapper.countPaged(tenantId, status);
        List<Customer> rows = customerMapper.listPaged(
                tenantId, status, safeSize, (safePage - 1) * safeSize);
        List<CustomerRow> items = rows.stream().map(this::toRow).toList();
        return new CustomerPage(items, total, safePage, safeSize);
    }

    /** 详情；不存在抛 {@link CustomerNotFoundException}。 */
    public CustomerRow detail(long tenantId, String id) {
        return toRow(requireOwned(tenantId, id));
    }

    /** 启停：{@code enabled=false} 即写 disabled。 */
    public CustomerRow setStatus(long tenantId, String id, boolean enabled) {
        requireOwned(tenantId, id);
        String status = enabled ? Customer.STATUS_ACTIVE : Customer.STATUS_DISABLED;
        customerMapper.updateStatus(tenantId, id, status, OffsetDateTime.now());
        return detail(tenantId, id);
    }

    /** 改展示名与配额（null 表示不改）。 */
    public CustomerRow updateProfile(long tenantId, String id, String displayName, String quota) {
        Customer current = requireOwned(tenantId, id);
        String nextName = displayName == null ? current.getDisplayName() : displayName;
        String nextQuota = quota == null ? current.getQuota() : quota;
        customerMapper.updateProfile(tenantId, id, nextName, nextQuota, OffsetDateTime.now());
        return detail(tenantId, id);
    }

    /**
     * 删除客户：先擦记忆、再软删客户（擦除失败则客户保留，可重试）。
     *
     * @return 擦除的记忆条目数
     */
    public long delete(long tenantId, String id) {
        Customer customer = requireOwned(tenantId, id);
        long erased = memoryErasurePort.eraseAll(tenantId, customer.getId());
        customerMapper.softDelete(tenantId, id, OffsetDateTime.now());
        return erased;
    }

    private Customer requireOwned(long tenantId, String id) {
        Customer customer = customerMapper.findActiveById(tenantId, id);
        if (customer == null) {
            throw new CustomerNotFoundException(id);
        }
        return customer;
    }

    private CustomerRow toRow(Customer customer) {
        Passport passport = customer.getPassportId() == null
                ? null : passportMapper.selectById(customer.getPassportId());
        String identifier = passport == null || passport.getIdentifier() == null
                ? "" : passport.getIdentifier();
        return new CustomerRow(
                customer.getId(),
                customer.getDisplayName() == null ? "" : customer.getDisplayName(),
                customer.getStatus(),
                mask(identifier),
                customer.getQuota(),
                customer.getCreatedAt(),
                customer.getUpdatedAt());
    }

    /** 只留尾部 4 位：{@code "7:host-user-1234"} → {@code "***1234"}。 */
    static String mask(String identifier) {
        if (identifier == null || identifier.isEmpty()) {
            return "";
        }
        if (identifier.length() <= 4) {
            return "***";
        }
        return "***" + identifier.substring(identifier.length() - 4);
    }

    /** 客户不存在（管理面 404）。 */
    public static final class CustomerNotFoundException extends RuntimeException {

        public CustomerNotFoundException(String id) {
            super("customer not found: " + id);
        }
    }
}
