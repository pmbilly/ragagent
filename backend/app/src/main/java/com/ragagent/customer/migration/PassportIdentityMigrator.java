package com.ragagent.customer.migration;

import com.ragagent.customer.domain.Passport;
import com.ragagent.customer.domain.PassportIdentifier;
import com.ragagent.customer.repository.PassportIdentifierRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.customer.service.PassportIdentityCodec;
import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * legacy passport 标识的一次性迁移：{@code passports.identifier = "tenantId:subject"} →
 * {@code passport_identifiers}（HMAC + AES-GCM）+ 回填 {@code passports.issuer}。
 *
 * <h2>为什么在 Java 里做</h2>
 * <p>哈希/加密需要部署密钥，SQL 拿不到；且幂等键是标识子表的唯一索引（冲突即跳过）。
 *
 * <h2>开关与幂等</h2>
 * <p>{@code ragagent.customer.passport-migration.enabled}（默认 false，dev/prod 显式打开）。
 * 逐批读 {@code issuer = ''} 的行，处理完回填 issuer 即退出下一批的筛选范围；
 * 重复启动只会碰到空批次。遇到无法解析的 identifier 形态（非 {@code 数字租户id:非空sub}）
 * 立即停止并 WARN，不猜格式——剩余行留给人工核对。</p>
 */
@Component
public class PassportIdentityMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PassportIdentityMigrator.class);

    /** 每批读取行数：控制单次启动的内存与 SQL 往返。 */
    static final int BATCH_SIZE = 200;

    private static final String TENANT_ISSUER_PREFIX = "tenant:";

    private final PassportRepository passportRepository;
    private final PassportIdentifierRepository identifierRepository;
    private final PassportIdentityCodec codec;
    private final boolean enabled;

    public PassportIdentityMigrator(PassportRepository passportRepository,
                                    PassportIdentifierRepository identifierRepository,
                                    PassportIdentityCodec codec,
                                    @Value("${ragagent.customer.passport-migration.enabled:false}")
                                    boolean enabled) {
        this.passportRepository = passportRepository;
        this.identifierRepository = identifierRepository;
        this.codec = codec;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        int migrated = 0;
        int skipped = 0;
        while (true) {
            List<Passport> batch = passportRepository.listLegacy(BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            int updated = 0;
            for (Passport passport : batch) {
                TenantSubject tenantSubject = parseLegacy(passport);
                if (tenantSubject == null) {
                    log.warn("legacy passport identifier 无法解析，迁移停止（passportId={}）",
                            passport.getId());
                    log.info("passport 标识迁移中止：已迁移 {} 行", migrated);
                    return;
                }
                String issuer = TENANT_ISSUER_PREFIX + tenantSubject.tenantId();
                if (insertIdentifier(passport.getId(), issuer, tenantSubject.subject())) {
                    migrated++;
                } else {
                    skipped++;
                }
                if (passportRepository.updateIssuer(passport.getId(), issuer, OffsetDateTime.now()) > 0) {
                    updated++;
                }
            }
            if (updated == 0) {
                // 没有任何行离开 legacy 集合（并发写入/异常）——避免无限重读
                log.warn("legacy passport 迁移无进展，停止（剩余行仍为 issuer=''）");
                break;
            }
        }
        log.info("passport 标识迁移完成：新增标识 {} 行，幂等跳过 {} 行", migrated, skipped);
    }

    /**
     * 解析 {@code tenantId:subject}；tenantId 必须是数字、sub 非空。
     *
     * @return null = 无法解析（调用方停止迁移，不猜）
     */
    private static TenantSubject parseLegacy(Passport passport) {
        String legacy = passport.getIdentifier() == null ? "" : passport.getIdentifier().trim();
        int colon = legacy.indexOf(':');
        if (colon <= 0 || colon == legacy.length() - 1) {
            return null;
        }
        String tenantId = legacy.substring(0, colon);
        if (!isDigits(tenantId)) {
            return null;
        }
        String subject = PassportIdentityCodec.normalizeSubject(legacy.substring(colon + 1));
        if (subject.isEmpty()) {
            return null;
        }
        return new TenantSubject(tenantId, subject);
    }

    /** 写标识行；唯一索引冲突视为已迁移（幂等）。返回 true = 本次新写入。 */
    private boolean insertIdentifier(Long passportId, String issuer, String subject) {
        PassportIdentifier identifier = new PassportIdentifier();
        identifier.setPassportId(passportId);
        identifier.setKind(PassportIdentifier.KIND_HOST_SSO);
        identifier.setIssuer(issuer);
        identifier.setCountryCode("");
        identifier.setIdentifierHash(codec.hash(PassportIdentifier.KIND_HOST_SSO, "", subject));
        identifier.setIdentifierEnc(codec.encrypt(subject));
        identifier.setCreatedAt(OffsetDateTime.now());
        identifier.setUpdatedAt(identifier.getCreatedAt());
        try {
            identifierRepository.insert(identifier);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    private static boolean isDigits(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private record TenantSubject(String tenantId, String subject) {
    }
}
