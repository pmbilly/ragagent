package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.ragagent.framework.persistence.TenantLineInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * TenantLine 开启时的启动冒烟：完整 Spring 上下文 + {@code tenant-line=auto}。
 *
 * <p>启动恢复、wiki 重放、IM 渠道拉起等 ApplicationReadyEvent 路径都必须有系统通道或
 * 逐租户作用域，否则上下文刷新阶段就会因“缺少租户上下文”失败——本用例把它们钉住。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class TenantLineStartupSmokeTest {

    @Autowired
    private MybatisPlusInterceptor interceptor;

    @Test
    @DisplayName("auto 档：上下文加载成功，插件链首位是 TenantLine")
    void contextLoadsWithTenantLine() {
        assertThat(interceptor.getInterceptors().get(0)).isInstanceOf(TenantLineInterceptor.class);
    }
}
