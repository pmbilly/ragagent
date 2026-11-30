package com.ragagent.modelruntime.tracing;

import com.ragagent.framework.tracing.langfuse.LangfuseConfig;
import com.ragagent.framework.tracing.langfuse.LangfuseEnvProperties;
import com.ragagent.framework.tracing.langfuse.LangfuseManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;

/**
 * langfuse 装配：启动即按环境变量安装单例；配置无效
 * （启用但缺 host/keys）直接抛异常拒启。
 *
 * <p>未设 LANGFUSE_* → 自动禁用（no-op 单例），零成本。</p>
 *
 * <p>取值走 {@link LangfuseEnvProperties} 的 {@code @ConfigurationProperties} 绑定。</p>
 */
public class LangfuseWiring implements InitializingBean, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LangfuseWiring.class);

    private final LangfuseEnvProperties envProperties;

    public LangfuseWiring(LangfuseEnvProperties envProperties) {
        this.envProperties = envProperties;
    }

    /** 失败即启动失败。 */
    @Override
    public void afterPropertiesSet() {
        LangfuseConfig cfg = LangfuseConfig.fromEnv(envProperties);
        LangfuseManager.init(cfg);
        if (!cfg.enabled()) {
            log.info("[Langfuse] disabled (no LANGFUSE_PUBLIC_KEY/SECRET_KEY)");
        }
    }

    /** 退出清理：终刷未导出 span。 */
    @Override
    public void destroy() {
        LangfuseManager.shutdown();
    }
}
