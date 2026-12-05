package com.ragagent.customer.service;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.customer.api.CustomerMemoryErasurePort;
import com.ragagent.customer.api.CustomerSessionErasurePort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.CustomerDeletion;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.domain.PassportIdentifier;
import com.ragagent.customer.repository.CustomerDeletionRepository;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.PassportIdentifierRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 客户生命周期删除：租户级（管理面删客户）与平台级（注销自然人）两级共用同一套擦除语义。
 *
 * <h2>顺序</h2>
 * <p>先擦记忆、再软删会话、最后软删客户；平台级再软删 passport 与全部标识，并写
 * {@code customer_deletions} 合规留痕。任何一步失败都可重试（各步幂等，客户行最后消失）。
 *
 * <h2>跨租户</h2>
 * <p>平台级枚举走系统通道一次读出该 passport 的全部 active customer；逐租户擦除时用
 * {@link TenantScope} 切换执行租户（身份面保持调用方），保证 TenantLine/RLS 仍按目标租户生效。
 * 平台级留痕（{@code tenant_id=0}）由系统通道写。</p>
 */
@Service
public class CustomerLifecycleService {

    private final CustomerRepository customerRepository;
    private final PassportRepository passportRepository;
    private final PassportIdentifierRepository identifierRepository;
    private final CustomerMemoryErasurePort memoryErasurePort;
    private final CustomerSessionErasurePort sessionErasurePort;
    private final CustomerDeletionRepository deletionRepository;
    private final AuditWritePort auditWritePort;

    public CustomerLifecycleService(CustomerRepository customerRepository,
                                    PassportRepository passportRepository,
                                    PassportIdentifierRepository identifierRepository,
                                    CustomerMemoryErasurePort memoryErasurePort,
                                    CustomerSessionErasurePort sessionErasurePort,
                                    CustomerDeletionRepository deletionRepository,
                                    AuditWritePort auditWritePort) {
        this.customerRepository = customerRepository;
        this.passportRepository = passportRepository;
        this.identifierRepository = identifierRepository;
        this.memoryErasurePort = memoryErasurePort;
        this.sessionErasurePort = sessionErasurePort;
        this.deletionRepository = deletionRepository;
        this.auditWritePort = auditWritePort;
    }

    /** 删除结果：擦除计数 + 是否命中已注销的 passport。 */
    public record DeleteOutcome(long memoriesErased, int sessionsDeleted, int customersDeleted,
                                boolean alreadyDeleted) {
    }

    /**
     * 租户级删除：擦记忆 → 软删会话与消息 → 软删客户 → 写注销留痕 + 审计。
     *
     * <p>语义不变（与单级删除时代一致）：调用方负责客户归属校验。</p>
     */
    public DeleteOutcome deleteCustomer(Customer customer) {
        long tenantId = customer.getTenantId();
        String customerId = IdCodec.format(customer.getId());
        long memories = memoryErasurePort.eraseAll(tenantId, customerId);
        int sessions = sessionErasurePort.deleteSessions(tenantId, customerId);
        customerRepository.softDelete(tenantId, customer.getId(), OffsetDateTime.now());
        Passport passport = passportRepository.selectById(customer.getPassportId());
        String identifierHash = primaryIdentifierHash(customer.getPassportId());
        String operator = operator();
        writeDeletion(new DeletionRow(CustomerDeletion.LEVEL_TENANT, tenantId, customer.getPassportId(),
                customer.getId(), passport, identifierHash, operator, memories, sessions));
        auditDeleted(tenantId, "customer", customerId, memories, sessions, "tenant");
        return new DeleteOutcome(memories, sessions, 1, false);
    }

    /**
     * 平台级注销：删除自然人在全部租户的客户数据，再软删 passport 与标识。
     *
     * @param issuer 宿主身份域（与 passport.issuer 逐字比较；不匹配按不存在处理）
     * @param identifierHash 定位该 passport 所用的标识哈希（留痕用，可空）
     */
    public DeleteOutcome deletePassport(String issuer, long passportId, String operator,
                                        String reason, String identifierHash) {
        Passport passport = passportRepository.selectById(passportId);
        if (passport == null || !issuer.equals(nullToEmpty(passport.getIssuer()))) {
            throw new PassportNotFoundException();
        }
        if (passport.getDeletedAt() != null) {
            return new DeleteOutcome(0, 0, 0, true);
        }
        List<Customer> customers = customerRepository.listActiveByPassport(passportId);
        TenantContextSnapshot base = TenantContextSnapshot.capture();
        long memories = 0;
        int sessions = 0;
        for (Customer customer : customers) {
            ErasureCounts counts = TenantScope.supply(base.withTenantId(customer.getTenantId()),
                    () -> eraseOne(customer));
            memories += counts.memories();
            sessions += counts.sessions();
        }
        String hash = identifierHash == null || identifierHash.isEmpty()
                ? primaryIdentifierHash(passportId) : identifierHash;
        String reasonText = nullToEmpty(reason);
        final long erasedMemories = memories;
        final int removedSessions = sessions;
        TenantSystemScope.run("客户平台级注销留痕", () -> {
            passportRepository.softDelete(passportId, OffsetDateTime.now());
            identifierRepository.softDeleteByPassport(passportId, OffsetDateTime.now());
            writeDeletion(new DeletionRow(CustomerDeletion.LEVEL_PLATFORM, 0L, passportId, null,
                    passport, hash, operator, erasedMemories, removedSessions).withReason(reasonText));
            auditDeleted(0L, "passport", IdCodec.format(passportId), erasedMemories, removedSessions,
                    "platform");
        });
        return new DeleteOutcome(memories, sessions, customers.size(), false);
    }

    /** 单租户擦除（在目标租户作用域内执行）：记忆 → 会话/消息 → 客户行。 */
    private ErasureCounts eraseOne(Customer customer) {
        long tenantId = customer.getTenantId();
        String customerId = IdCodec.format(customer.getId());
        long memories = memoryErasurePort.eraseAll(tenantId, customerId);
        int sessions = sessionErasurePort.deleteSessions(tenantId, customerId);
        customerRepository.softDelete(tenantId, customer.getId(), OffsetDateTime.now());
        return new ErasureCounts(memories, sessions);
    }

    /** 主标识哈希（passport 名下第一条标识；无标识时为空串）。 */
    private String primaryIdentifierHash(Long passportId) {
        List<PassportIdentifier> identifiers = identifierRepository.listActiveByPassport(passportId);
        return identifiers.isEmpty() ? "" : nullToEmpty(identifiers.get(0).getIdentifierHash());
    }

    private void writeDeletion(DeletionRow row) {
        CustomerDeletion deletion = new CustomerDeletion();
        deletion.setLevel(row.level());
        deletion.setTenantId(row.tenantId());
        deletion.setPassportId(row.passportId());
        deletion.setCustomerId(row.customerId());
        deletion.setIssuer(row.passport() == null ? "" : nullToEmpty(row.passport().getIssuer()));
        deletion.setIdentifierHash(nullToEmpty(row.identifierHash()));
        deletion.setOperator(nullToEmpty(row.operator()));
        deletion.setReason(nullToEmpty(row.reason()));
        deletion.setErasedMemories(row.memories());
        deletion.setDeletedSessions(row.sessions());
        deletion.setCreatedAt(OffsetDateTime.now());
        deletionRepository.insert(deletion);
    }

    private void auditDeleted(long tenantId, String targetType, String targetId, long memories,
                              int sessions, String level) {
        auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                tenantId,
                nullToEmpty(TenantContext.currentUserId()),
                nullToEmpty(TenantContext.currentRole()),
                AuditAction.CUSTOMER_DELETED,
                targetType,
                targetId,
                "",
                "",
                "",
                "success",
                "{\"level\":\"" + level + "\",\"memoriesErased\":" + memories
                        + ",\"sessionsDeleted\":" + sessions + "}"));
    }

    private static String operator() {
        String userId = nullToEmpty(TenantContext.currentUserId());
        return userId.isEmpty() ? "system" : userId;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 擦除计数。 */
    private record ErasureCounts(long memories, int sessions) {
    }

    /** 留痕行参数。 */
    private record DeletionRow(String level, long tenantId, Long passportId, Long customerId,
                               Passport passport, String identifierHash, String operator,
                               long memories, int sessions, String reason) {

        DeletionRow(String level, long tenantId, Long passportId, Long customerId, Passport passport,
                    String identifierHash, String operator, long memories, int sessions) {
            this(level, tenantId, passportId, customerId, passport, identifierHash, operator,
                    memories, sessions, "");
        }

        DeletionRow withReason(String value) {
            return new DeletionRow(level, tenantId, passportId, customerId, passport,
                    identifierHash, operator, memories, sessions, value);
        }
    }

    /** passport 不存在或 issuer 不匹配（对外 404，不暴露存在性）。 */
    public static final class PassportNotFoundException extends RuntimeException {
    }
}
