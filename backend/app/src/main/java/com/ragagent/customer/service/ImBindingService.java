package com.ragagent.customer.service;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.customer.api.ImBindingPort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.domain.ImBindingCode;
import com.ragagent.customer.domain.ImCustomerBinding;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.ImBindingCodeRepository;
import com.ragagent.customer.repository.ImCustomerBindingRepository;
import com.ragagent.framework.persistence.IdCodec;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * IM 绑定：6 位码签发/消费（库存 HMAC）、绑定解析与解绑。
 *
 * <h2>绑定码</h2>
 * <p>一次使用、10 分钟过期；签发新码作废该客户未使用的旧码。码 HT 空间只有 1e6，
 * 库存 HMAC（部署密钥）而不是裸哈希；查询天然带租户（TenantLine/RLS），跨租户同码不可见。</p>
 *
 * <h2>绑定后</h2>
 * <p>{@code im_user:<platform>:<openid>} 主体升级为 {@code customer:<customerId>}，
 * IM 消息与 widget/console 客户态共用同一记忆空间。</p>
 */
@Service
public class ImBindingService {

    /** 绑定码寿命（分钟）。 */
    static final int CODE_TTL_MINUTES = 10;

    private static final int CODE_MAX_RETRIES = 5;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ImCustomerBindingRepository bindingRepository;
    private final ImBindingCodeRepository codeRepository;
    private final CustomerRepository customerRepository;
    private final PassportIdentityCodec codec;
    private final AuditWritePort auditWritePort;

    public ImBindingService(ImCustomerBindingRepository bindingRepository,
                            ImBindingCodeRepository codeRepository,
                            CustomerRepository customerRepository,
                            PassportIdentityCodec codec,
                            AuditWritePort auditWritePort) {
        this.bindingRepository = bindingRepository;
        this.codeRepository = codeRepository;
        this.customerRepository = customerRepository;
        this.codec = codec;
        this.auditWritePort = auditWritePort;
    }

    public String resolveCustomerId(long tenantId, String platform, String openId) {
        String p = normalizePart(platform, 32);
        String o = normalizePart(openId, 255);
        if (p.isEmpty() || o.isEmpty()) {
            return "";
        }
        ImCustomerBinding binding = bindingRepository.findActive(p, o);
        return binding == null ? "" : IdCodec.format(binding.getCustomerId());
    }

    public ImBindingPort.BindResult bind(long tenantId, String platform, String openId, String code) {
        String p = normalizePart(platform, 32);
        String o = normalizePart(openId, 255);
        String normalizedCode = normalizeCode(code);
        if (p.isEmpty() || o.isEmpty() || normalizedCode.isEmpty()) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.NOT_FOUND);
        }
        String hash = codec.hash("im_binding", "", normalizedCode);
        ImBindingCode row = codeRepository.findByHash(hash);
        OffsetDateTime now = OffsetDateTime.now();
        if (row == null || row.getTenantId() == null || row.getTenantId() != tenantId) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.NOT_FOUND);
        }
        if (row.getUsedAt() != null) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.USED);
        }
        if (!row.getExpiresAt().isAfter(now)) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.EXPIRED);
        }
        if (bindingRepository.findActive(p, o) != null) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.ALREADY_BOUND);
        }
        if (codeRepository.markUsed(row.getId(), now) == 0) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.USED);
        }
        try {
            bindingRepository.insert(newBinding(tenantId, p, o, row.getCustomerId()));
        } catch (DuplicateKeyException e) {
            return new ImBindingPort.BindResult(ImBindingPort.BindResult.ALREADY_BOUND);
        }
        audit(AuditAction.CUSTOMER_IM_BOUND, row.getCustomerId(), tenantId, p);
        return new ImBindingPort.BindResult(ImBindingPort.BindResult.OK);
    }

    public ImBindingPort.IssuedCode issueCode(long tenantId, long customerId) {
        Customer customer = customerRepository.findActiveById(tenantId, customerId);
        if (customer == null) {
            throw new CustomerAdminService.CustomerNotFoundException(customerId);
        }
        OffsetDateTime now = OffsetDateTime.now();
        codeRepository.expireUnused(customerId, now);
        OffsetDateTime expiresAt = now.plusMinutes(CODE_TTL_MINUTES);
        for (int attempt = 0; attempt < CODE_MAX_RETRIES; attempt++) {
            String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            ImBindingCode row = new ImBindingCode();
            row.setTenantId(tenantId);
            row.setCustomerId(customerId);
            row.setCodeHash(codec.hash("im_binding", "", code));
            row.setExpiresAt(expiresAt);
            row.setCreatedAt(now);
            try {
                codeRepository.insert(row);
                return new ImBindingPort.IssuedCode(code, expiresAt);
            } catch (DuplicateKeyException e) {
                // 码空间碰撞：换一个重试
            }
        }
        throw new IllegalStateException("unable to allocate a unique IM binding code");
    }

    public void unbind(long tenantId, long customerId, String platform, String openId) {
        String p = normalizePart(platform, 32);
        String o = normalizePart(openId, 255);
        if (p.isEmpty() || o.isEmpty()) {
            return;
        }
        int removed = bindingRepository.softDelete(customerId, p, o, OffsetDateTime.now());
        if (removed > 0) {
            audit(AuditAction.CUSTOMER_IM_UNBOUND, customerId, tenantId, p);
        }
    }

    private static ImCustomerBinding newBinding(long tenantId, String platform, String openId,
                                                Long customerId) {
        ImCustomerBinding binding = new ImCustomerBinding();
        binding.setTenantId(tenantId);
        binding.setPlatform(platform);
        binding.setOpenid(openId);
        binding.setCustomerId(customerId);
        binding.setBoundAt(OffsetDateTime.now());
        return binding;
    }

    private void audit(String action, Long customerId, long tenantId, String platform) {
        auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                tenantId,
                "",
                "",
                action,
                "customer",
                IdCodec.format(customerId),
                "",
                "",
                "",
                "success",
                "{\"platform\":\"" + platform + "\"}"));
    }

    /** 平台/openid 归一化：trim；超长或空返回空串。 */
    private static String normalizePart(String value, int maxLength) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.length() <= maxLength ? trimmed : "";
    }

    /** 绑定码归一化：必须是 6 位数字。 */
    private static String normalizeCode(String code) {
        String trimmed = code == null ? "" : code.trim();
        if (trimmed.length() != 6) {
            return "";
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                return "";
            }
        }
        return trimmed;
    }
}
