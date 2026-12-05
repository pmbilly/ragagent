package com.ragagent.auth.service.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.auth.api.RiskControlConfig;
import com.ragagent.auth.api.RiskControlConfigPort;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.system.service.SystemSettingService;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import org.springframework.stereotype.Service;

/**
 * 平台风控预算配置：{@code system_settings} 全局默认 + {@code tenants.risk_control_config} 覆盖。
 *
 * <p>读侧每次实时解析（配置改后立即生效）；写侧全量替换租户覆盖列。</p>
 */
@Service
public class RiskControlConfigService implements RiskControlConfigPort {

    private final TenantService tenantService;
    private final SystemSettingService settings;

    public RiskControlConfigService(TenantService tenantService, SystemSettingService settings) {
        this.tenantService = tenantService;
        this.settings = settings;
    }

    @Override
    public RiskControlConfig resolve(long tenantId) {
        RiskControlConfig base = globalDefaults();
        Object override = tenantService.riskControlConfig(tenantId);
        return merge(base, JsonMappers.toJsonNode(override));
    }

    @Override
    public boolean exists(long tenantId) {
        return tenantService.exists(tenantId);
    }

    @Override
    public void update(long tenantId, RiskControlConfig config) {
        if (!tenantService.exists(tenantId)) {
            throw BizException.of(TenantCode.TENANT_NOT_FOUND, 404);
        }
        tenantService.updateRiskControlConfig(tenantId, toJson(config));
    }

    private RiskControlConfig globalDefaults() {
        return new RiskControlConfig(
                bool("risk_control.enabled", "RAGAGENT_RISK_CONTROL_ENABLED", false),
                number("risk_control.tenant_hourly_tokens", "RAGAGENT_RISK_CONTROL_TENANT_HOURLY_TOKENS"),
                number("risk_control.tenant_daily_tokens", "RAGAGENT_RISK_CONTROL_TENANT_DAILY_TOKENS"),
                number("risk_control.user_hourly_tokens", "RAGAGENT_RISK_CONTROL_USER_HOURLY_TOKENS"),
                number("risk_control.user_daily_tokens", "RAGAGENT_RISK_CONTROL_USER_DAILY_TOKENS"),
                number("risk_control.user_hourly_requests", "RAGAGENT_RISK_CONTROL_USER_HOURLY_REQUESTS"),
                number("risk_control.user_daily_requests", "RAGAGENT_RISK_CONTROL_USER_DAILY_REQUESTS"));
    }

    private static RiskControlConfig merge(RiskControlConfig base, JsonNode override) {
        if (override == null || !override.isObject()) {
            return base;
        }
        return new RiskControlConfig(
                override.has("enabled") ? override.path("enabled").asBoolean(base.enabled()) : base.enabled(),
                value(override, "tenantHourlyTokens", base.tenantHourlyTokens()),
                value(override, "tenantDailyTokens", base.tenantDailyTokens()),
                value(override, "userHourlyTokens", base.userHourlyTokens()),
                value(override, "userDailyTokens", base.userDailyTokens()),
                value(override, "userHourlyRequests", base.userHourlyRequests()),
                value(override, "userDailyRequests", base.userDailyRequests()));
    }

    private static long value(JsonNode node, String field, long fallback) {
        JsonNode value = node.get(field);
        return value != null && value.isNumber() ? Math.max(0, value.asLong()) : fallback;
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

    private static ObjectNode toJson(RiskControlConfig config) {
        ObjectNode node = JsonMappers.lenient().createObjectNode();
        node.put("enabled", config.enabled());
        node.put("tenantHourlyTokens", config.tenantHourlyTokens());
        node.put("tenantDailyTokens", config.tenantDailyTokens());
        node.put("userHourlyTokens", config.userHourlyTokens());
        node.put("userDailyTokens", config.userDailyTokens());
        node.put("userHourlyRequests", config.userHourlyRequests());
        node.put("userDailyRequests", config.userDailyRequests());
        return node;
    }
}
