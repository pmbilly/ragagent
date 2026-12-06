package com.ragagent.auth.api;

/**
 * 平台风控预算配置（全平台一份）：0 = 不限；{@code enabled=false} 时不做预检与告警。
 *
 * <p>契约类型：auth 从 system_settings 解析，session 预算检查与告警共用。</p>
 */
public record RiskControlConfig(
        boolean enabled,
        long tenantHourlyTokens,
        long tenantDailyTokens,
        long userHourlyTokens,
        long userDailyTokens,
        long userHourlyRequests,
        long userDailyRequests) {

    /** 全关（未启用或配置缺失时的兜底）。 */
    public static RiskControlConfig disabled() {
        return new RiskControlConfig(false, 0, 0, 0, 0, 0, 0);
    }
}
