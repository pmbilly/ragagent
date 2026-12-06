package com.ragagent.auth.api;

/**
 * 平台风控预算配置端口：读取全平台生效值。
 *
 * <p>实现留在 auth（平台配置属主）；session 的预检与告警只经本契约。</p>
 */
public interface RiskControlConfigPort {

    /** 全平台生效配置（system_settings 全局一份）。 */
    RiskControlConfig resolve();
}
