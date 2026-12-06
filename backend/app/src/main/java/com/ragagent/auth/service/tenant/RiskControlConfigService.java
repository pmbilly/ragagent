package com.ragagent.auth.service.tenant;

import com.ragagent.auth.api.RiskControlConfig;
import com.ragagent.auth.api.RiskControlConfigPort;
import com.ragagent.auth.system.service.SystemSettingService;
import org.springframework.stereotype.Service;

/**
 * 平台风控预算配置：{@code system_settings} 全局一份，所有租户共用。
 *
 * <p>读侧每次实时解析（配置改后立即生效）；写侧走系统设置接口。</p>
 */
@Service
public class RiskControlConfigService implements RiskControlConfigPort {

    private final SystemSettingService settings;

    public RiskControlConfigService(SystemSettingService settings) {
        this.settings = settings;
    }

    @Override
    public RiskControlConfig resolve() {
        return new RiskControlConfig(
                bool("risk_control.enabled", "RAGAGENT_RISK_CONTROL_ENABLED", false),
                number("risk_control.tenant_hourly_tokens", "RAGAGENT_RISK_CONTROL_TENANT_HOURLY_TOKENS"),
                number("risk_control.tenant_daily_tokens", "RAGAGENT_RISK_CONTROL_TENANT_DAILY_TOKENS"),
                number("risk_control.user_hourly_tokens", "RAGAGENT_RISK_CONTROL_USER_HOURLY_TOKENS"),
                number("risk_control.user_daily_tokens", "RAGAGENT_RISK_CONTROL_USER_DAILY_TOKENS"),
                number("risk_control.user_hourly_requests", "RAGAGENT_RISK_CONTROL_USER_HOURLY_REQUESTS"),
                number("risk_control.user_daily_requests", "RAGAGENT_RISK_CONTROL_USER_DAILY_REQUESTS"));
    }

    private long number(String key, String env) {
        try {
            return Math.max(0, settings.getInt(key, env, 0));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private boolean bool(String key, String env, boolean def) {
        try {
            return settings.getBool(key, env, def);
        } catch (RuntimeException e) {
            return def;
        }
    }
}
