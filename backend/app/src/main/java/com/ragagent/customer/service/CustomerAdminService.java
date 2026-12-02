package com.ragagent.customer.service;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.customer.api.CustomerActivityPort;
import com.ragagent.customer.api.CustomerMemoryErasurePort;
import com.ragagent.customer.api.CustomerMemoryStatsPort;
import com.ragagent.customer.api.CustomerSessionErasurePort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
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

    private final CustomerRepository customerRepository;
    private final PassportRepository passportRepository;
    private final CustomerMemoryErasurePort memoryErasurePort;
    private final CustomerMemoryStatsPort memoryStatsPort;
    private final CustomerActivityPort activityPort;
    private final CustomerSessionErasurePort sessionErasurePort;
    private final AuditWritePort auditWritePort;

    public CustomerAdminService(CustomerRepository customerRepository, PassportRepository passportRepository,
                                CustomerMemoryErasurePort memoryErasurePort,
                                CustomerMemoryStatsPort memoryStatsPort,
                                CustomerActivityPort activityPort,
                                CustomerSessionErasurePort sessionErasurePort,
                                AuditWritePort auditWritePort) {
        this.customerRepository = customerRepository;
        this.passportRepository = passportRepository;
        this.memoryErasurePort = memoryErasurePort;
        this.memoryStatsPort = memoryStatsPort;
        this.activityPort = activityPort;
        this.sessionErasurePort = sessionErasurePort;
        this.auditWritePort = auditWritePort;
    }

    /** 分页结果。 */
    public record CustomerPage(List<CustomerRow> items, long total, int page, int size) {
    }

    /** 列表/详情行：敏感标识已脱敏。 */
    public record CustomerRow(String id, String displayName, String status, String identifierMasked,
                              int memoryCount, int sessionCount, long messageCount,
                              OffsetDateTime lastActiveAt,
                              OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /** 分页查询：{@code status} 为空表示不过滤。 */
    public CustomerPage list(long tenantId, String status, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        long total = customerRepository.countPaged(tenantId, status);
        List<Customer> rows = customerRepository.listPaged(
                tenantId, status, safeSize, (safePage - 1) * safeSize);
        List<String> ids = rows.stream().map(customer -> IdCodec.format(customer.getId())).toList();
        Map<String, Integer> counts = memoryStatsPort.itemCounts(tenantId, ids);
        Map<String, CustomerActivityPort.Activity> activities = activityPort.activities(tenantId, ids);
        List<CustomerRow> items = rows.stream()
                .map((customer) -> {
                    String id = IdCodec.format(customer.getId());
                    return toRow(customer,
                            counts.getOrDefault(id, 0),
                            activities.getOrDefault(id, CustomerActivityPort.Activity.empty()));
                })
                .toList();
        return new CustomerPage(items, total, safePage, safeSize);
    }

    /** 详情；不存在抛 {@link CustomerNotFoundException}。 */
    public CustomerRow detail(long tenantId, long id) {
        Customer customer = requireOwned(tenantId, id);
        String formattedId = IdCodec.format(customer.getId());
        List<String> ids = List.of(formattedId);
        int memoryCount = memoryStatsPort.itemCounts(tenantId, ids).getOrDefault(formattedId, 0);
        CustomerActivityPort.Activity activity = activityPort.activities(tenantId, ids)
                .getOrDefault(formattedId, CustomerActivityPort.Activity.empty());
        return toRow(customer, memoryCount, activity);
    }

    /** 启停：{@code enabled=false} 即写 disabled。 */
    public CustomerRow setStatus(long tenantId, long id, boolean enabled) {
        requireOwned(tenantId, id);
        String status = enabled ? Customer.STATUS_ACTIVE : Customer.STATUS_DISABLED;
        customerRepository.updateStatus(tenantId, id, status, OffsetDateTime.now());
        return detail(tenantId, id);
    }

    /** 改展示名与配额（null 表示不改）。 */
    public CustomerRow updateProfile(long tenantId, long id, String displayName) {
        Customer current = requireOwned(tenantId, id);
        String nextName = displayName == null ? current.getDisplayName() : displayName;
        customerRepository.updateProfile(tenantId, id, nextName, OffsetDateTime.now());
        return detail(tenantId, id);
    }

    /** 删除结果：擦除的记忆条数 + 软删的会话数。 */
    public record DeleteOutcome(long memoriesErased, int sessionsDeleted) {
    }

    /**
     * 删除客户：擦记忆 → 软删会话与消息 → 软删客户 → 写审计。
     *
     * <p>顺序刻意如此：任何一步抛错都会让客户保留，可重试；客户行软删放在最后，
     * 保证"看不见的客户"其数据一定已经清干净。</p>
     */
    public DeleteOutcome delete(long tenantId, long id) {
        Customer customer = requireOwned(tenantId, id);
        String formattedId = IdCodec.format(customer.getId());
        long memories = memoryErasurePort.eraseAll(tenantId, formattedId);
        int sessions = sessionErasurePort.deleteSessions(tenantId, formattedId);
        customerRepository.softDelete(tenantId, id, OffsetDateTime.now());
        auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                tenantId,
                nullToEmpty(TenantContext.currentUserId()),
                nullToEmpty(TenantContext.currentRole()),
                AuditAction.CUSTOMER_DELETED,
                "customer",
                formattedId,
                "",
                "",
                "",
                "success",
                "{\"memoriesErased\":" + memories + ",\"sessionsDeleted\":" + sessions + "}"));
        return new DeleteOutcome(memories, sessions);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private Customer requireOwned(long tenantId, long id) {
        Customer customer = customerRepository.findActiveById(tenantId, id);
        if (customer == null) {
            throw new CustomerNotFoundException(id);
        }
        return customer;
    }

    private CustomerRow toRow(Customer customer, int memoryCount,
                              CustomerActivityPort.Activity activity) {
        Passport passport = customer.getPassportId() == null
                ? null : passportRepository.selectById(customer.getPassportId());
        String identifier = passport == null || passport.getIdentifier() == null
                ? "" : passport.getIdentifier();
        return new CustomerRow(
                IdCodec.format(customer.getId()),
                customer.getDisplayName() == null ? "" : customer.getDisplayName(),
                customer.getStatus(),
                mask(identifier),
                memoryCount,
                activity.sessionCount(),
                activity.messageCount(),
                activity.lastActiveAt(),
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

        public CustomerNotFoundException(long id) {
            super("customer not found: " + id);
        }
    }
}
