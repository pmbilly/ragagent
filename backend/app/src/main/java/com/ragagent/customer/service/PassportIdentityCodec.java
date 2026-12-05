package com.ragagent.customer.service;

import com.ragagent.framework.security.CryptoService;
import com.ragagent.framework.security.Hashes;
import com.ragagent.framework.security.IdentityCryptoProperties;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 身份标识的归一化、HMAC 查找键与 AES 密文。
 *
 * <h2>为什么是 HMAC 而不是裸 SHA-256</h2>
 * <p>手机号/邮箱的取值空间小，裸摘要可被彩虹表反推；查找键用带部署密钥的
 * HMAC-SHA256。哈希输入按标识类型拼装，手机号带上独立区号（{@code 86|138...} 与
 * {@code 1|138...} 不撞）。issuer 不进哈希输入——跨品牌同名号码由唯一索引的
 * issuer 维度隔离。</p>
 *
 * <h2>归一化口径</h2>
 * <ul>
 *   <li>手机号：只去空格/横线/括号（不补区号、不改国家码）；剩非数字即无效；</li>
 *   <li>区号：纯数字 1–8 位；只给号码不给区号按"缺失"处理（调用方丢弃该标识）；</li>
 *   <li>邮箱：trim + 小写。</li>
 * </ul>
 *
 * <h2>密钥</h2>
 * <p>{@code RAGAGENT_IDENTITY_HMAC_KEY} 未配置且 {@code hmac-required=false}（测试档）
 * 时进程内随机生成并 WARN；{@code hmac-required=true}（生产）缺配置直接启动失败——
 * 随机兜底会让重启后全部标识失配，等于把所有老客户变成新用户。</p>
 */
@Service
public class PassportIdentityCodec {

    /** 身份标识密文前缀：与渠道密钥的 {@code enc:v1:} 区分，避免同类密文被跨用途解密。 */
    public static final String PID_ENC_PREFIX = "pid:v1:";

    private static final Logger log = LoggerFactory.getLogger(PassportIdentityCodec.class);

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] hmacKey;

    private final CryptoService cryptoService;

    public PassportIdentityCodec(IdentityCryptoProperties properties, CryptoService cryptoService) {
        String configured = properties.hmacKey().trim();
        if (configured.isEmpty()) {
            if (properties.hmacRequired()) {
                throw new IllegalStateException("RAGAGENT_IDENTITY_HMAC_KEY 未配置而 "
                        + "ragagent.identity.hmac-required=true——身份标识查找键不能随机兜底"
                        + "（重启后全部标识哈希失配），请在部署环境注入稳定密钥");
            }
            byte[] generated = new byte[32];
            RANDOM.nextBytes(generated);
            this.hmacKey = generated;
            log.warn("identity hmac key 未配置：使用进程内随机密钥（仅限测试/本地；重启后标识失配）");
        } else {
            this.hmacKey = configured.getBytes(StandardCharsets.UTF_8);
        }
        this.cryptoService = cryptoService;
    }

    /** 标识查找键：64 位小写 hex。输入在内部按类型归一化（调用方传原文即可）。 */
    public String hash(String kind, String countryCode, String value) {
        String input = switch (kind) {
            case "phone" -> "phone|" + normalizeCountryCode(countryCode) + "|" + normalizePhone(value);
            case "email" -> "email|" + normalizeEmail(value);
            case "host_sso" -> "host_sso|" + normalizeSubject(value);
            default -> kind + "|" + value;
        };
        if (value != null && !value.isEmpty() && input.endsWith("|")) {
            throw new IllegalArgumentException("identifier kind " + kind + " normalized to empty");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacKey, HMAC_ALGORITHM));
            return Hashes.hex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    /** 标识密文（{@code pid:v1:} + base64url(nonce||ciphertext)）；无 AES 密钥时按开发档原样返回。 */
    public String encrypt(String value) {
        return cryptoService.encryptAESGCM(value, cryptoService.getAESKey(), PID_ENC_PREFIX);
    }

    /** 标识解密；无 {@code pid:v1:} 前缀按原文返回（开发档明文兼容）。 */
    public String decrypt(String stored) {
        return cryptoService.decryptAESGCM(stored, cryptoService.getAESKey(), PID_ENC_PREFIX);
    }

    /** 手机号归一化：去空格/横线/括号并去掉可选的 {@code +}；非法返回空串。 */
    public static String normalizePhone(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t' || c == '-' || c == '(' || c == ')') {
                continue;
            }
            out.append(c);
        }
        String digits = out.toString();
        if (digits.startsWith("+")) {
            digits = digits.substring(1);
        }
        if (digits.isEmpty() || !allDigits(digits)) {
            return "";
        }
        return digits;
    }

    /** 区号归一化：纯数字 1–8 位（容忍前导 {@code +}）；非法返回空串。 */
    public static String normalizeCountryCode(String raw) {
        if (raw == null) {
            return "";
        }
        String code = raw.trim();
        if (code.startsWith("+")) {
            code = code.substring(1);
        }
        if (code.isEmpty() || code.length() > 8 || !allDigits(code)) {
            return "";
        }
        return code;
    }

    /** 邮箱归一化：trim + 小写。 */
    public static String normalizeEmail(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** 宿主主体：token 校验已 trim，这里兜底去首尾空白。 */
    public static String normalizeSubject(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static boolean allDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
