package com.ragagent.config;

import com.ragagent.framework.persistence.TenantAwareDataSource;
import com.ragagent.framework.persistence.TenantDatabaseBinding;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 租户感知 DataSource 装配：PostgreSQL 用 {@link TenantAwareDataSource} 包一层
 * （借出绑定 {@code app.tenant_id}、归还清理），H2/其它库显式 no-op。
 *
 * <p>{@code ragagent.persistence.tenant-binding=off} 可整体关闭绑定（排障用；
 * 关闭后 RLS 批次不会回退到属主连接的安全网，仅限本地）。</p>
 */
@Configuration
public class TenantDataSourceWiring {

    @Bean(destroyMethod = "close")
    @Primary
    public DataSource dataSource(DataSourceProperties properties,
                                 @Value("${ragagent.persistence.tenant-binding:auto}") String mode) {
        DataSource target = properties.initializeDataSourceBuilder().build();
        if (!"auto".equalsIgnoreCase(mode) || !isPostgres(properties)) {
            return target;
        }
        TenantAwareDataSource aware = new TenantAwareDataSource(target);
        TenantDatabaseBinding.register(aware);
        return aware;
    }

    private static boolean isPostgres(DataSourceProperties properties) {
        String url = properties.getUrl();
        if (url != null && url.startsWith("jdbc:postgresql:")) {
            return true;
        }
        String driver = properties.getDriverClassName();
        return driver != null && driver.contains("postgresql");
    }
}
