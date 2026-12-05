package com.ragagent.framework.persistence;

import com.baomidou.mybatisplus.core.exceptions.MybatisPlusException;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.ragagent.framework.tenant.TenantContext;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.schema.Column;

/**
 * 租户列注入口径：
 *
 * <ul>
 * <li>普通表：{@code tenant_id = 当前租户}；缺上下文/0/负数直接抛错（不返回 0/null 放行）。</li>
 * <li>全局表（D 类）与 {@code tenants}：不注入——它们由系统通道显式访问。</li>
 * <li>共享目录表（B 类）：只有 {@code SharedCatalogStatements} 登记的读语句跳过注入
 * （语句自带「本租户 + 内置」范围）；其余语句照常注入，隐藏内置行。</li>
 * <li>INSERT 已显式写 {@code tenant_id} 时不再加列（避免重复列）。</li>
 * </ul>
 */
public final class TenantLineSqlHandler implements TenantLineHandler {

    /** D 类全局表 + tenants + JobRunr 系统表（S 类）：不注入。 */
    private static final Set<String> NO_TENANT_COLUMN_TABLES = Set.of(
            "users", "passports", "passport_identifiers", "system_settings", "tenants",
            "jobrunr_migrations", "jobrunr_jobs", "jobrunr_recurring_jobs",
            "jobrunr_backgroundjobservers", "jobrunr_metadata");

    /** B 类共享目录表。 */
    private static final Set<String> SHARED_CATALOG_TABLES = Set.of(
            "skills", "models", "mcp_services", "custom_agents");

    private final Set<String> sharedCatalogStatements;

    public TenantLineSqlHandler(Set<String> sharedCatalogStatements) {
        this.sharedCatalogStatements = Set.copyOf(sharedCatalogStatements);
    }

    @Override
    public Expression getTenantId() {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId <= 0) {
            throw new MybatisPlusException("缺少租户上下文，拒绝自动注入租户条件（TenantLine）："
                    + "语句 " + TenantLineInterceptor.currentStatementId()
                    + "；租户表读取/写入必须带 TenantContext 或走系统通道");
        }
        return new LongValue(tenantId);
    }

    @Override
    public String getTenantIdColumn() {
        return "tenant_id";
    }

    @Override
    public boolean ignoreTable(String tableName) {
        String table = normalize(tableName);
        if (NO_TENANT_COLUMN_TABLES.contains(table)) {
            return true;
        }
        if (SHARED_CATALOG_TABLES.contains(table)) {
            return sharedCatalogStatements.contains(TenantLineInterceptor.currentStatementId());
        }
        return false;
    }

    @Override
    public boolean ignoreInsert(List<Column> columns, String tenantIdColumn) {
        for (Column column : columns) {
            if (column.getColumnName() != null
                    && column.getColumnName().replace("\"", "").equalsIgnoreCase("tenant_id")) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String tableName) {
        String name = tableName == null ? "" : tableName.trim().toLowerCase(Locale.ROOT);
        name = name.replace("\"", "");
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }
}
