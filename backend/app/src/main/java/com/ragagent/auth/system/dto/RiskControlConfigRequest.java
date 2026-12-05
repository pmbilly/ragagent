package com.ragagent.auth.system.dto;

import com.ragagent.auth.api.RiskControlConfig;

/**
 * 平台风控预算配置请求体：0 = 不限（全量替换租户覆盖）。
 */
public record RiskControlConfigRequest(
        Boolean enabled,
        Long tenantHourlyTokens,
        Long tenantDailyTokens,
        Long userHourlyTokens,
        Long userDailyTokens,
        Long userHourlyRequests,
        Long userDailyRequests) {

    /** 缺失字段按 0（不限），enabled 缺失按 false。 */
    public RiskControlConfig toConfig() {
        return new RiskControlConfig(
                Boolean.TRUE.equals(enabled),
                value(tenantHourlyTokens), value(tenantDailyTokens),
                value(userHourlyTokens), value(userDailyTokens),
                value(userHourlyRequests), value(userDailyRequests));
    }

    private static long value(Long v) {
        return v == null || v < 0 ? 0 : v;
    }
}
