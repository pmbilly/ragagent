package com.ragagent.framework.error;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务码全局注册表：域配置类启动时把 {@link DomainCode} 枚举注册进来，
 * 重复数字码 / 非法模块段 / 非法系统号在启动即失败（fail-fast）。
 *
 * <p>模块号按蓝图统一分配（001～022、030～033），见蓝图 roadmap 3.3；
 * 序号只增不复用，废弃码保留枚举并标 deprecated，防止新场景复用旧语义。</p>
 *
 * <p>本类只做**结构校验与唯一性**，不管文案（资源完整性由资源测试保证）；
 * 业务码 → 对外响应码的集中映射在 {@link ErrorResponseCodeMapper}，不在此处。</p>
 */
public final class CodeCache {

    /** 系统号固定 001。 */
    private static final String SYSTEM_SEGMENT = "001";

    /** 允许的模块段（蓝图 roadmap 3.3：001～022 业务模块 + 030～033 第二阶段）。 */
    private static final Set<Integer> ALLOWED_MODULES = Set.of(
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22,
            30, 31, 32, 33);

    /** code → 注册来源描述（枚举类名），用于重复注册报错定位。 */
    private static final Map<Integer, String> REGISTRY = new ConcurrentHashMap<>();

    private CodeCache() {
    }

    /**
     * 注册一个枚举的全部业务码；同码重复注册、非法码形抛 {@link IllegalStateException}。
     * 幂等：同一 owner 重复注册（如多个配置类引用）不视为冲突。
     * owner 只取类名用于重复注册报错定位，不约束其类型。
     */
    public static void register(Class<?> owner, DomainCode... codes) {
        String ownerName = owner.getSimpleName();
        for (DomainCode code : codes) {
            validate(code.code(), ownerName);
            String prev = REGISTRY.putIfAbsent(code.code(), ownerName);
            if (prev != null && !prev.equals(ownerName)) {
                throw new IllegalStateException(
                        "业务码重复注册: " + code.code() + " 已由 " + prev + " 注册，冲突方 " + ownerName);
            }
        }
    }

    /** 业务码是否已注册。 */
    public static boolean isRegistered(int code) {
        return REGISTRY.containsKey(code);
    }

    /** 未注册码直接失败（编程错误，测试与启动校验用；渲染防御分支另走英文兜底）。 */
    public static void requireRegistered(int code) {
        if (!REGISTRY.containsKey(code)) {
            throw new IllegalStateException("业务码未注册: " + code + "（域配置类启动时必须 CodeCache.register）");
        }
    }

    /** 已注册业务码快照（资源完整性测试遍历用）。 */
    public static List<Integer> registeredCodes() {
        List<Integer> out = new ArrayList<>(REGISTRY.keySet());
        Collections.sort(out);
        return out;
    }

    /** 测试专用：清空注册表（生产勿用）。 */
    static void resetForTests() {
        REGISTRY.clear();
    }

    private static void validate(int code, String ownerName) {
        String s = String.valueOf(code);
        if (s.length() != 10) {
            throw new IllegalStateException(ownerName + " 业务码必须为 10 位: " + code);
        }
        if (s.charAt(0) != '1') {
            throw new IllegalStateException(ownerName + " 业务码首位必须为 1: " + code);
        }
        if (!s.startsWith(SYSTEM_SEGMENT, 1)) {
            throw new IllegalStateException(ownerName + " 业务码系统号必须为 " + SYSTEM_SEGMENT + ": " + code);
        }
        int module = Integer.parseInt(s.substring(4, 7));
        if (!ALLOWED_MODULES.contains(module)) {
            throw new IllegalStateException(ownerName + " 业务码模块段非法（允许 001-022/030-033）: " + code);
        }
        int serial = Integer.parseInt(s.substring(7));
        if (serial == 0) {
            throw new IllegalStateException(ownerName + " 业务码序号从 001 起，不得为 000: " + code);
        }
    }
}
