package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.persistence.IgnoreTenant;
import com.ragagent.framework.persistence.TenantDatabaseScope;
import com.ragagent.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

/** {@code @IgnoreTenant} 的代理行为：注解方法进 system，普通方法保持当前租户。 */
class TenantSystemChannelAspectTest {

    static class Probe {

        @IgnoreTenant(purpose = "切面测试")
        public String systemValue() {
            return TenantDatabaseScope.settingValue();
        }

        public String normalValue() {
            return TenantDatabaseScope.settingValue();
        }
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    private static Probe proxy() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Probe());
        factory.addAspect(new TenantSystemChannelAspect());
        return factory.getProxy();
    }

    @Test
    @DisplayName("注解方法在 system 作用域执行，退出恢复当前租户")
    void annotatedMethodUsesSystemScope() {
        TenantContext.set(5L, null, null, false, null, false);

        assertThat(proxy().systemValue()).isEqualTo("system");
        assertThat(TenantDatabaseScope.settingValue()).isEqualTo("5");
    }

    @Test
    @DisplayName("未注解方法不受影响")
    void normalMethodUnchanged() {
        TenantContext.set(5L, null, null, false, null, false);

        assertThat(proxy().normalValue()).isEqualTo("5");
    }
}
