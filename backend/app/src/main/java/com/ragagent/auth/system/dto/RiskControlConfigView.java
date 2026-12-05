package com.ragagent.auth.system.dto;

import com.ragagent.auth.api.RiskControlConfig;

/**
 * 平台风控预算配置视图：租户生效值（全局默认已合并）。
 */
public record RiskControlConfigView(
        boolean enabled,
        long tenantHourlyTokens,
        long tenantDailyTokens,
        long userHourlyTokens,
        long userDailyTokens,
        long userHourlyRequests,
        long userDailyRequests) {

    public static RiskControlConfigView from(RiskControlConfig config) {
        return new RiskControlConfigView(config.enabled(), config.tenantHourlyTokens(),
                config.tenantDailyTokens(), config.userHourlyTokens(), config.userDailyTokens(),
                config.userHourlyRequests(), config.userDailyRequests());
    }
}
