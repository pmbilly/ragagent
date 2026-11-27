package com.ragagent.channel.support;

import com.ragagent.channel.api.ChannelCode;

import java.util.Set;

/**
 * 渠道客户登录模式：取值集合与归一化。
 *
 * <p>三种取值：{@code anonymous}（仅访客）、{@code upgradeable}（访客可升级为客户）、
 * {@code required}（必须登录）。不在集合内的输入一律回落 {@code anonymous}——
 * 与 headerTitleMode 同口径：非法值不报错，避免第三方页面因配置误写整体不可用。</p>
 */
public final class ChannelAuthModes {

    public static final String ANONYMOUS = "anonymous";
    public static final String UPGRADEABLE = "upgradeable";
    public static final String REQUIRED = "required";

    private static final Set<String> SUPPORTED = Set.of(ANONYMOUS, UPGRADEABLE, REQUIRED);

    private ChannelAuthModes() {
    }

    /** 归一化：去空白后必须在集合内，否则回落 {@link #ANONYMOUS}（只用于读取存量行）。 */
    public static String normalize(String mode) {
        String trimmed = mode == null ? "" : mode.trim();
        return SUPPORTED.contains(trimmed) ? trimmed : ANONYMOUS;
    }

    /** 严格校验：写入路径（create/update）拒绝未知值，不静默回落。 */
    public static boolean isValid(String mode) {
        return mode != null && SUPPORTED.contains(mode.trim());
    }

    /**
     * 写入路径校验：未知值 400（与 headerTitleMode 的静默回落不同——安全开关不猜）。
     * 缺键（null）放行：新建渠道按 DB 默认 anonymous 起步。
     */
    public static void requireValid(String mode) {
        if (mode != null && !SUPPORTED.contains(mode.trim())) {
            throw EmbedError.validation(ChannelCode.AUTH_MODE_INVALID);
        }
    }

    /** 归一后的值（写入路径先 {@link #isValid} 再取）。 */
    public static String normalized(String mode) {
        return mode.trim();
    }
}
