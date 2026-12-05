package com.ragagent.customer.service;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.customer.api.CustomerCode;
import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.domain.PassportIdentifier;
import com.ragagent.customer.repository.PassportIdentifierRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * 平台面护照风控与宿主注销：按标识定位自然人、启停护照、平台级注销。
 *
 * <h2>越权收敛</h2>
 * <p>按标识定位一律带 issuer（宿主 API Key 的租户域）：不同品牌方的同名 {@code sub}
 * 或同号码互不可见，不匹配按不存在（404）处理。平台管理面按哈希跨 issuer 查询时只回
 * 脱敏标识与护照状态，不回原文。</p>
 */
@Service
public class PassportAdminService {

    /** 平台查询单页上限。 */
    static final int MAX_RESULTS = 20;

    private final PassportRepository passportRepository;
    private final PassportIdentifierRepository identifierRepository;
    private final CustomerLifecycleService lifecycleService;
    private final PassportIdentityCodec codec;
    private final AuditWritePort auditWritePort;

    public PassportAdminService(PassportRepository passportRepository,
                                PassportIdentifierRepository identifierRepository,
                                CustomerLifecycleService lifecycleService,
                                PassportIdentityCodec codec,
                                AuditWritePort auditWritePort) {
        this.passportRepository = passportRepository;
        this.identifierRepository = identifierRepository;
        this.lifecycleService = lifecycleService;
        this.codec = codec;
        this.auditWritePort = auditWritePort;
    }

    /** 护照视图：标识只回脱敏尾部。 */
    public record PassportView(String passportId, String issuer, String status, String kind,
                               String countryCode, String identifierHash, String maskedIdentifier,
                               OffsetDateTime createdAt) {
    }

    /** 宿主注销：标识定位 → 平台级注销；issuer 不匹配按不存在。 */
    public CustomerLifecycleService.DeleteOutcome deleteByIdentifier(
            String issuer, String kind, String countryCode, String identifier, String reason) {
        Normalized normalized = normalize(kind, countryCode, identifier);
        String hash = codec.hash(normalized.kind(), normalized.countryCode(), normalized.value());
        PassportIdentifier row = identifierRepository.findActive(issuer, normalized.kind(),
                normalized.countryCode(), hash);
        if (row == null) {
            CustomerLifecycleService.DeleteOutcome repeated = alreadyDeletedOutcome(
                    issuer, normalized, hash);
            if (repeated != null) {
                return repeated;
            }
            throw new CustomerLifecycleService.PassportNotFoundException();
        }
        Passport passport = passportRepository.selectById(row.getPassportId());
        if (passport == null || passport.getDeletedAt() != null) {
            throw new CustomerLifecycleService.PassportNotFoundException();
        }
        return lifecycleService.deletePassport(issuer, passport.getId(), operator(), reason, hash);
    }

    /** 已删标识 + 已删护照 → 幂等结果；其余返回 null（按不存在处理）。 */
    private CustomerLifecycleService.DeleteOutcome alreadyDeletedOutcome(
            String issuer, Normalized normalized, String hash) {
        PassportIdentifier tombstone = identifierRepository.findDeleted(issuer, normalized.kind(),
                normalized.countryCode(), hash);
        if (tombstone == null) {
            return null;
        }
        Passport passport = passportRepository.selectById(tombstone.getPassportId());
        if (passport != null && passport.getDeletedAt() != null
                && issuer.equals(nullToEmpty(passport.getIssuer()))) {
            return new CustomerLifecycleService.DeleteOutcome(0, 0, 0, true);
        }
        return null;
    }

    /**
     * 平台查询：给哈希，或给 kind + 明文（内部现算哈希）。
     *
     * @param identifierHash 64 位 hex（与 kind/identifier 二选一）
     */
    public List<PassportView> search(String identifierHash, String kind, String countryCode,
                                     String identifier) {
        String hash = resolveHash(identifierHash, kind, countryCode, identifier);
        List<PassportIdentifier> rows = identifierRepository.listActiveByHash(hash, MAX_RESULTS);
        List<PassportView> views = new ArrayList<>();
        for (PassportIdentifier row : rows) {
            Passport passport = passportRepository.selectById(row.getPassportId());
            if (passport == null || passport.getDeletedAt() != null) {
                continue;
            }
            views.add(toView(passport, row));
        }
        return views;
    }

    /** 平台风控：启停护照（active/disabled）。 */
    public PassportView setStatus(long passportId, String status, String reason) {
        String next = status == null ? "" : status.trim().toLowerCase(Locale.ROOT);
        if (!Passport.STATUS_ACTIVE.equals(next) && !Passport.STATUS_DISABLED.equals(next)) {
            throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
        }
        Passport passport = passportRepository.selectById(passportId);
        if (passport == null || passport.getDeletedAt() != null) {
            throw new CustomerLifecycleService.PassportNotFoundException();
        }
        String previous = passport.getStatus();
        passportRepository.updateStatus(passportId, next, OffsetDateTime.now());
        auditStatusChanged(passportId, previous, next, reason);
        passport.setStatus(next);
        List<PassportIdentifier> identifiers = identifierRepository.listActiveByPassport(passportId);
        return toView(passport, identifiers.isEmpty() ? null : identifiers.get(0));
    }

    /** 校验并归一化明文标识；kind 仅限三种可注销标识。 */
    private static Normalized normalize(String kind, String countryCode, String identifier) {
        String k = kind == null ? "" : kind.trim();
        String normalized;
        String code = "";
        if (PassportIdentifier.KIND_HOST_SSO.equals(k)) {
            normalized = PassportIdentityCodec.normalizeSubject(identifier);
        } else if (PassportIdentifier.KIND_EMAIL.equals(k)) {
            normalized = PassportIdentityCodec.normalizeEmail(identifier);
        } else if (PassportIdentifier.KIND_PHONE.equals(k)) {
            code = PassportIdentityCodec.normalizeCountryCode(countryCode);
            normalized = PassportIdentityCodec.normalizePhone(identifier);
            if (code.isEmpty() || normalized.isEmpty()) {
                throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
            }
        } else {
            throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
        }
        if (normalized.isEmpty()) {
            throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
        }
        return new Normalized(k, code, normalized);
    }

    /** 查询哈希：显式 hash 或明文现算；两者都缺按 400。 */
    private String resolveHash(String identifierHash, String kind, String countryCode,
                               String identifier) {
        if (identifierHash != null && !identifierHash.trim().isEmpty()) {
            String hash = identifierHash.trim().toLowerCase(Locale.ROOT);
            if (hash.length() != 64 || !isHex(hash)) {
                throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
            }
            return hash;
        }
        if (identifier == null || identifier.trim().isEmpty() || kind == null || kind.trim().isEmpty()) {
            throw BizException.of(CustomerCode.REQUEST_BODY_INVALID, 400);
        }
        Normalized normalized = normalize(kind, countryCode, identifier);
        return codec.hash(normalized.kind(), normalized.countryCode(), normalized.value());
    }

    private PassportView toView(Passport passport, PassportIdentifier identifier) {
        if (identifier == null) {
            return new PassportView(IdCodec.format(passport.getId()), nullToEmpty(passport.getIssuer()),
                    passport.getStatus(), "", "", "", "", passport.getCreatedAt());
        }
        String masked = CustomerAdminService.mask(codec.decrypt(identifier.getIdentifierEnc()));
        return new PassportView(IdCodec.format(passport.getId()), nullToEmpty(passport.getIssuer()),
                passport.getStatus(), identifier.getKind(), nullToEmpty(identifier.getCountryCode()),
                nullToEmpty(identifier.getIdentifierHash()), masked, passport.getCreatedAt());
    }

    private void auditStatusChanged(long passportId, String previous, String next, String reason) {
        String detail = "{\"from\":\"" + nullToEmpty(previous) + "\",\"to\":\"" + nullToEmpty(next)
                + "\",\"reason\":\"" + jsonEscape(reason) + "\"}";
        auditWritePort.logBestEffort(new AuditWritePort.AuditRecord(
                0L,
                nullToEmpty(TenantContext.currentUserId()),
                nullToEmpty(TenantContext.currentRole()),
                AuditAction.PASSPORT_STATUS_CHANGED,
                "passport",
                IdCodec.format(passportId),
                "",
                "",
                "",
                "success",
                detail));
    }

    /** 操作者：登录用户 id 优先，回落主体 storageId（API Key / 系统调用）。 */
    private static String operator() {
        String userId = nullToEmpty(TenantContext.currentUserId());
        if (!userId.isEmpty()) {
            return userId;
        }
        TenantContext.Principal principal = TenantContext.currentPrincipal();
        return principal == null ? "system" : principal.type() + ":" + principal.id();
    }

    private static String jsonEscape(String value) {
        return nullToEmpty(value).replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean alpha = c >= 'a' && c <= 'f';
            if (!digit && !alpha) {
                return false;
            }
        }
        return true;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 归一化后的标识。 */
    private record Normalized(String kind, String countryCode, String value) {
    }
}
