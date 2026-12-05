package com.ragagent.customer.service;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.domain.PassportIdentifier;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.PassportIdentifierRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 客户账号的落库入口：宿主身份 → passport → 租户内 customer。
 *
 * <h2>身份归一（全局护照）</h2>
 * <p>issuer 缺省 {@code tenant:<tenantId>}（同一 issuer 下不同租户共享 passport），
 * 宿主自定义 {@code iss} 时按其隔离品牌域。标识查找走 {@code passport_identifiers}
 * 的 HMAC 键；未命中时回落 legacy 明文列（只读 {@code issuer = ''} 的行）并顺手回填，
 * 保证存量数据与新链路共存。</p>
 *
 * <h2>身份合并</h2>
 * <p>手机号命中已有 passport 时，只把 host_sso 标识追加到该 passport 并写审计，
 * <b>不搬动</b>任何客户档案/记忆（合并策略需单独批准）。邮箱/手机号在新建 passport
 * 时作为附属标识写入；已被占用的标识跳过，不做自动合并。</p>
 *
 * <h2>并发</h2>
 * <p>唯一索引兜底（标识子表与 {@code (tenant_id, passport_id)}）：并发首登时后到者
 * 插入会撞唯一键，此时回读已存在的行；多建的 passport 立即软删（孤儿不可见）。</p>
 */
@Service
public class CustomerAccountService {

    private static final String TENANT_ISSUER_PREFIX = "tenant:";

    private final PassportRepository passportRepository;
    private final PassportIdentifierRepository identifierRepository;
    private final CustomerRepository customerRepository;
    private final PassportIdentityCodec codec;
    private final AuditWritePort auditWritePort;
    private final CustomerLifecycleService lifecycleService;

    public CustomerAccountService(PassportRepository passportRepository,
                                  PassportIdentifierRepository identifierRepository,
                                  CustomerRepository customerRepository,
                                  PassportIdentityCodec codec,
                                  AuditWritePort auditWritePort,
                                  CustomerLifecycleService lifecycleService) {
        this.passportRepository = passportRepository;
        this.identifierRepository = identifierRepository;
        this.customerRepository = customerRepository;
        this.codec = codec;
        this.auditWritePort = auditWritePort;
        this.lifecycleService = lifecycleService;
    }

    /**
     * 按宿主身份确保客户档案存在，返回 customerId。
     *
     * @param tenantId 渠道所属租户
     * @param identity 宿主身份事实（subject 必填，其余可选）
     */
    public long ensure(long tenantId, CustomerAccountPort.HostIdentity identity) {
        String issuer = issuerOf(tenantId, identity.issuer());
        String subject = PassportIdentityCodec.normalizeSubject(identity.subject());
        if (subject.isEmpty()) {
            throw new IllegalArgumentException("host subject is required");
        }
        Passport passport = findByIdentifier(issuer, subject);
        if (passport == null) {
            passport = adoptLegacy(issuer, subject);
        }
        if (passport == null) {
            passport = adoptByPhone(tenantId, issuer, subject, identity);
        }
        if (passport == null) {
            passport = createPassport(tenantId, issuer, subject, identity);
        }
        if (Passport.STATUS_DISABLED.equals(passport.getStatus())) {
            throw new CustomerAccountPort.CustomerDisabledException(IdCodec.format(passport.getId()));
        }
        Customer customer = customerRepository.findActive(tenantId, passport.getId());
        if (customer == null) {
            return insertCustomer(tenantId, passport.getId(), identity.displayName(),
                    identity.avatar()).getId();
        }
        // 停用即拒：宿主禁用的客户不能靠"再换一次票"复活；解禁后同一身份照常进入
        if (Customer.STATUS_DISABLED.equals(customer.getStatus())) {
            throw new CustomerAccountPort.CustomerDisabledException(IdCodec.format(customer.getId()));
        }
        return refreshProfile(tenantId, customer, identity.displayName(), identity.avatar()).getId();
    }

    /** 启停状态：管理面停用的客户或平台停用的护照在换票/改归/建会话入口全部 403。 */
    public boolean isActive(long tenantId, long customerId) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        if (customer == null || !Customer.STATUS_ACTIVE.equals(customer.getStatus())) {
            return false;
        }
        Passport passport = passportRepository.selectById(customer.getPassportId());
        return passport != null && passport.getDeletedAt() == null
                && Passport.STATUS_ACTIVE.equals(passport.getStatus());
    }

    /**
     * 客户展示档案（挂件身份自读用）：不存在或护照被平台停用返回 {@code null}；
     * 名字/头像缺省为空串。
     */
    public CustomerAccountPort.CustomerProfile findProfile(long tenantId, long customerId) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        if (customer == null) {
            return null;
        }
        Passport passport = passportRepository.selectById(customer.getPassportId());
        if (passport == null || passport.getDeletedAt() != null
                || !Passport.STATUS_ACTIVE.equals(passport.getStatus())) {
            return null;
        }
        return new CustomerAccountPort.CustomerProfile(
                customer.getDisplayName() == null ? "" : customer.getDisplayName(),
                customer.getAvatar() == null ? "" : customer.getAvatar());
    }

    /**
     * 客户自助注销（平台级）：按当前租户客户档案找到自然人，删除其全部租户数据。
     *
     * <p>端点默认关闭（{@code embed.self-delete-enabled=false}）；开启后语义与宿主注销一致。</p>
     */
    public CustomerAccountPort.SelfDeleteResult deleteSelf(long tenantId, long customerId, String reason) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        if (customer == null) {
            throw new CustomerAccountPort.CustomerNotFoundException(IdCodec.format(customerId));
        }
        Passport passport = passportRepository.selectById(customer.getPassportId());
        if (passport == null) {
            throw new CustomerAccountPort.CustomerNotFoundException(IdCodec.format(customerId));
        }
        String issuer = nullToEmpty(passport.getIssuer());
        CustomerLifecycleService.DeleteOutcome outcome = lifecycleService.deletePassport(
                issuer, passport.getId(), selfOperator(customerId), reason, null);
        return new CustomerAccountPort.SelfDeleteResult(outcome.alreadyDeleted(),
                outcome.customersDeleted(), outcome.memoriesErased(), outcome.sessionsDeleted());
    }

    private static String selfOperator(long customerId) {
        return "customer:" + IdCodec.format(customerId);
    }

    /** issuer 缺省回落 {@code tenant:<tenantId>}。 */
    public static String issuerOf(long tenantId, String declaredIssuer) {
        String issuer = declaredIssuer == null ? "" : declaredIssuer.trim();
        return issuer.isEmpty() ? TENANT_ISSUER_PREFIX + tenantId : issuer;
    }

    /** 按 host_sso 标识查找有效 passport。 */
    private Passport findByIdentifier(String issuer, String subject) {
        PassportIdentifier row = identifierRepository.findActive(issuer,
                PassportIdentifier.KIND_HOST_SSO, "", codec.hash(PassportIdentifier.KIND_HOST_SSO, "", subject));
        return row == null ? null : validPassport(row.getPassportId());
    }

    /**
     * legacy 双读：{@code passport.identifier = tenantId:subject} 且 {@code issuer = ''}。
     * 命中即回填标识与新 issuer（迁移器未开启时的自愈路径）；标识并发被抢时改用它方 passport。
     */
    private Passport adoptLegacy(String issuer, String subject) {
        if (!issuer.startsWith(TENANT_ISSUER_PREFIX)) {
            return null;
        }
        String tenantPart = issuer.substring(TENANT_ISSUER_PREFIX.length());
        Passport legacy = passportRepository.findActive(Passport.KIND_HOST_SSO, tenantPart + ":" + subject);
        if (legacy == null || legacy.getDeletedAt() != null || !nullToEmpty(legacy.getIssuer()).isEmpty()) {
            return null;
        }
        if (!linkIdentifier(legacy.getId(), issuer, subject)) {
            Passport adopted = findByIdentifier(issuer, subject);
            return adopted == null ? null : adopted;
        }
        passportRepository.updateIssuer(legacy.getId(), issuer, OffsetDateTime.now());
        legacy.setIssuer(issuer);
        return legacy;
    }

    /**
     * 手机号命中已有 passport：追加 host_sso 标识并审计；不搬动既有数据。
     * 只给号码不给区号、或号码/区号非法 → 视为缺失。
     */
    private Passport adoptByPhone(long tenantId, String issuer, String subject,
                                  CustomerAccountPort.HostIdentity identity) {
        String countryCode = PassportIdentityCodec.normalizeCountryCode(identity.phoneCountryCode());
        String phone = PassportIdentityCodec.normalizePhone(identity.phone());
        if (countryCode.isEmpty() || phone.isEmpty()) {
            return null;
        }
        PassportIdentifier row = identifierRepository.findActive(issuer, PassportIdentifier.KIND_PHONE,
                countryCode, codec.hash(PassportIdentifier.KIND_PHONE, countryCode, phone));
        if (row == null) {
            return null;
        }
        Passport passport = validPassport(row.getPassportId());
        if (passport == null) {
            return null;
        }
        if (!linkIdentifier(passport.getId(), issuer, subject)) {
            Passport adopted = findByIdentifier(issuer, subject);
            return adopted == null ? null : adopted;
        }
        auditIdentityLinked(tenantId, passport.getId());
        return passport;
    }

    /** 新建 passport（不透明占位填 legacy 列）+ host_sso 标识；失败时回读并发赢家的 passport。 */
    private Passport createPassport(long tenantId, String issuer, String subject,
                                    CustomerAccountPort.HostIdentity identity) {
        Passport passport = new Passport();
        passport.setKind(Passport.KIND_HOST_SSO);
        passport.setIdentifier("pid:" + UUID.randomUUID());
        passport.setIssuer(issuer);
        passport.setStatus(Passport.STATUS_ACTIVE);
        passport.setCreatedAt(OffsetDateTime.now());
        passport.setUpdatedAt(passport.getCreatedAt());
        passportRepository.insert(passport);
        if (!linkIdentifier(passport.getId(), issuer, subject)) {
            Passport winner = findByIdentifier(issuer, subject);
            if (winner != null) {
                passportRepository.softDelete(passport.getId(), OffsetDateTime.now());
                return winner;
            }
        }
        linkOptionalIdentifier(passport.getId(), issuer, identity);
        return passport;
    }

    /** 手机号/邮箱作为附属标识写入；冲突（已被占用）跳过，不自动合并。 */
    private void linkOptionalIdentifier(Long passportId, String issuer,
                                        CustomerAccountPort.HostIdentity identity) {
        String countryCode = PassportIdentityCodec.normalizeCountryCode(identity.phoneCountryCode());
        String phone = PassportIdentityCodec.normalizePhone(identity.phone());
        if (!countryCode.isEmpty() && !phone.isEmpty()) {
            insertIdentifierIgnoringConflict(passportId, PassportIdentifier.KIND_PHONE, issuer,
                    countryCode, phone);
        }
        String email = PassportIdentityCodec.normalizeEmail(identity.email());
        if (!email.isEmpty()) {
            insertIdentifierIgnoringConflict(passportId, PassportIdentifier.KIND_EMAIL, issuer, "", email);
        }
    }

    /** 追加 host_sso 标识；唯一键冲突返回 false（标识已被占用）。 */
    private boolean linkIdentifier(Long passportId, String issuer, String subject) {
        return insertIdentifierIgnoringConflict(passportId, PassportIdentifier.KIND_HOST_SSO,
                issuer, "", subject);
    }

    private boolean insertIdentifierIgnoringConflict(Long passportId, String kind, String issuer,
                                                     String countryCode, String value) {
        PassportIdentifier identifier = new PassportIdentifier();
        identifier.setPassportId(passportId);
        identifier.setKind(kind);
        identifier.setIssuer(issuer);
        identifier.setCountryCode(countryCode);
        identifier.setIdentifierHash(codec.hash(kind, countryCode, value));
        identifier.setIdentifierEnc(codec.encrypt(value));
        identifier.setCreatedAt(OffsetDateTime.now());
        identifier.setUpdatedAt(identifier.getCreatedAt());
        try {
            identifierRepository.insert(identifier);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    private Passport validPassport(Long passportId) {
        Passport passport = passportRepository.selectById(passportId);
        return passport == null || passport.getDeletedAt() != null ? null : passport;
    }

    private void auditIdentityLinked(long tenantId, Long passportId) {
        auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                tenantId,
                nullToEmpty(TenantContext.currentUserId()),
                nullToEmpty(TenantContext.currentRole()),
                AuditAction.CUSTOMER_IDENTITY_LINKED,
                "passport",
                IdCodec.format(passportId),
                "",
                "",
                "",
                "success",
                "{\"kind\":\"" + PassportIdentifier.KIND_PHONE + "\"}"));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * 宿主每次登录都可能改名/换头像；有变化就同步，列表展示才是"宿主传来的用户名"而不是首次登录时的快照。
     *
     * <p>空值表示宿主这次没传，不覆盖已有值。</p>
     */
    private Customer refreshProfile(long tenantId, Customer customer, String displayName, String avatar) {
        String nextName = displayName == null ? "" : displayName.trim();
        String nextAvatar = avatar == null ? "" : avatar.trim();
        boolean nameChanged = !nextName.isEmpty()
                && !nextName.equals(customer.getDisplayName() == null ? "" : customer.getDisplayName());
        boolean avatarChanged = !nextAvatar.isEmpty()
                && !nextAvatar.equals(customer.getAvatar() == null ? "" : customer.getAvatar());
        if (!nameChanged && !avatarChanged) {
            return customer;
        }
        String mergedName = nameChanged ? nextName : customer.getDisplayName();
        String mergedAvatar = avatarChanged ? nextAvatar : customer.getAvatar();
        customerRepository.updateProfile(tenantId, customer.getId(), mergedName,
                OffsetDateTime.now());
        customer.setDisplayName(mergedName);
        customer.setAvatar(mergedAvatar);
        return customer;
    }

    private Customer insertCustomer(long tenantId, Long passportId, String displayName, String avatar) {
        Customer customer = new Customer();
        customer.setTenantId(tenantId);
        customer.setPassportId(passportId);
        customer.setDisplayName(displayName);
        customer.setAvatar(avatar);
        customer.setStatus(Customer.STATUS_ACTIVE);
        customer.setCreatedAt(OffsetDateTime.now());
        customer.setUpdatedAt(customer.getCreatedAt());
        try {
            customerRepository.insert(customer);
            return customer;
        } catch (DuplicateKeyException e) {
            Customer existing = customerRepository.findActive(tenantId, passportId);
            if (existing == null) {
                throw e;
            }
            return existing;
        }
    }
}
