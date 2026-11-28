package com.ragagent.framework.error;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

/**
 * 对外响应码的集中映射：对外响应码即十位业务码。
 *
 * <p>所有用户侧出口经本映射取响应码；响应码选择只允许集中在错误写出器
 * （GlobalExceptionHandler / 错误写出原语），不允许 controller 自行决定输出什么码。</p>
 *
 * <p>业务码在注册时登记一条旧响应码，登记表用于判定裸码是否在册；
 * 未登记的纯文案按 HTTP 语义回落通用段（与 {@code AppError.ofHttpStatus} 分派口径一致）。</p>
 */
public final class ErrorResponseCodeMapper {

    /** 业务码 → 对外响应码。 */
    private static final Map<Integer, Integer> NEW_TO_LEGACY = new ConcurrentHashMap<>();

    private ErrorResponseCodeMapper() {
    }

    /** 登记一条业务码 → 对外响应码映射（域注册时调用；幂等，重复登记不同值视为错误）。 */
    public static void register(int businessCode, int legacyResponseCode) {
        Integer prev = NEW_TO_LEGACY.putIfAbsent(businessCode, legacyResponseCode);
        if (prev != null && prev != legacyResponseCode) {
            throw new IllegalStateException(
                    "业务码 " + businessCode + " 的对外响应码映射冲突: " + prev + " vs " + legacyResponseCode);
        }
    }

    /** 批量登记（枚举注册处调用）。 */
    public static void registerAll(DomainCode[] codes, ToIntFunction<DomainCode> legacyOf) {
        for (DomainCode code : codes) {
            register(code.code(), legacyOf.applyAsInt(code));
        }
    }

    /**
     * 对外响应码：业务码直接对外（十位）。
     *
     * @param httpStatus 未使用的兼容参数（保留调用点签名）
     */
    public static int legacyCodeOf(DomainCode code, int httpStatus) {
        return code.code();
    }

    /**
     * 对外响应码（int 重载，渲染出口只有裸业务码时使用）：
     * 已登记业务码返回自身；未登记的纯文案仍按 HTTP 语义回落通用段。
     */
    public static int legacyCodeOf(int businessCode, int httpStatus) {
        return NEW_TO_LEGACY.containsKey(businessCode) ? businessCode : byHttpStatus(httpStatus);
    }

    private static int byHttpStatus(int httpStatus) {
        return switch (httpStatus) {
            case 400 -> ErrorCode.BAD_REQUEST.value();
            case 401 -> ErrorCode.UNAUTHORIZED.value();
            case 403 -> ErrorCode.FORBIDDEN.value();
            case 404 -> ErrorCode.NOT_FOUND.value();
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED.value();
            case 409 -> ErrorCode.CONFLICT.value();
            case 429 -> ErrorCode.TOO_MANY_REQUESTS.value();
            case 503 -> ErrorCode.SERVICE_UNAVAILABLE.value();
            default -> ErrorCode.INTERNAL_SERVER.value();
        };
    }

    /** 测试专用：清空映射表（生产勿用）。 */
    static void resetForTests() {
        NEW_TO_LEGACY.clear();
    }
}
