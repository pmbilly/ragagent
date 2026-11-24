package com.ragagent.customer.service;

import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.PassportRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 客户账号的落库入口：宿主身份 → passport → 租户内 customer。
 *
 * <h2>身份归一</h2>
 * <p>{@code passport.identifier = "{tenantId}:{sub}"}：同一宿主用户在同一租户的多个渠道归到同一条
 * passport，从而共用一份客户档案与记忆；跨租户各自独立。</p>
 *
 * <h2>并发</h2>
 * <p>唯一索引兜底（{@code (kind, identifier)} 与 {@code (tenant_id, passport_id)}）：并发首登时后到者
 * 插入会撞唯一键，此时回读已存在的行。</p>
 */
@Service
public class CustomerAccountService {

    private final PassportRepository passportRepository;
    private final CustomerRepository customerRepository;

    public CustomerAccountService(PassportRepository passportRepository,
                                  CustomerRepository customerRepository) {
        this.passportRepository = passportRepository;
        this.customerRepository = customerRepository;
    }

    /**
     * 按宿主身份确保客户档案存在，返回 customerId。
     *
     * @param tenantId    渠道所属租户
     * @param subject     宿主域内稳定用户 id（已验签）
     * @param displayName 可选展示名
     * @param avatar      可选头像
     */
    public String ensure(long tenantId, String subject, String displayName, String avatar) {
        String identifier = tenantId + ":" + subject;
        Passport passport = passportRepository.findActive(Passport.KIND_HOST_SSO, identifier);
        if (passport == null) {
            passport = insertPassport(identifier);
        }
        Customer customer = customerRepository.findActive(tenantId, passport.getId());
        if (customer == null) {
            return insertCustomer(tenantId, passport.getId(), displayName, avatar).getId();
        }
        // 停用即拒：宿主禁用的客户不能靠"再换一次票"复活；解禁后同一身份照常进入
        if (Customer.STATUS_DISABLED.equals(customer.getStatus())) {
            throw new CustomerAccountPort.CustomerDisabledException(customer.getId());
        }
        return refreshProfile(tenantId, customer, displayName, avatar).getId();
    }

    /** 启停状态：管理面停用的客户在换票/改归/建会话入口全部 403。 */
    public boolean isActive(long tenantId, String customerId) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        return customer != null && Customer.STATUS_ACTIVE.equals(customer.getStatus());
    }

    /**
     * 客户展示档案（挂件身份自读用）：不存在返回 {@code null}；名字/头像缺省为空串。
     */
    public CustomerAccountPort.CustomerProfile findProfile(long tenantId, String customerId) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        if (customer == null) {
            return null;
        }
        return new CustomerAccountPort.CustomerProfile(
                customer.getDisplayName() == null ? "" : customer.getDisplayName(),
                customer.getAvatar() == null ? "" : customer.getAvatar());
    }

    private Passport insertPassport(String identifier) {
        Passport passport = new Passport();
        passport.setId(UUID.randomUUID().toString());
        passport.setKind(Passport.KIND_HOST_SSO);
        passport.setIdentifier(identifier);
        passport.setStatus(Passport.STATUS_ACTIVE);
        passport.setCreatedAt(OffsetDateTime.now());
        passport.setUpdatedAt(passport.getCreatedAt());
        try {
            passportRepository.insert(passport);
            return passport;
        } catch (DuplicateKeyException e) {
            Passport existing = passportRepository.findActive(Passport.KIND_HOST_SSO, identifier);
            if (existing == null) {
                throw e;
            }
            return existing;
        }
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
        customerRepository.updateProfile(tenantId, customer.getId(), mergedName, customer.getQuota(),
                OffsetDateTime.now());
        customer.setDisplayName(mergedName);
        customer.setAvatar(mergedAvatar);
        return customer;
    }

    private Customer insertCustomer(long tenantId, String passportId, String displayName, String avatar) {
        Customer customer = new Customer();
        customer.setId(UUID.randomUUID().toString());
        customer.setTenantId(tenantId);
        customer.setPassportId(passportId);
        customer.setDisplayName(displayName);
        customer.setAvatar(avatar);
        customer.setStatus(Customer.STATUS_ACTIVE);
        customer.setQuota("{}");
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
