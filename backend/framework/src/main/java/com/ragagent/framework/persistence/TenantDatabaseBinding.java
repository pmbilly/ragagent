package com.ragagent.framework.persistence;

/**
 * 租户数据库绑定的进程级注册点：由装配层把 {@link TenantAwareDataSource} 注册进来，
 * {@link TenantSystemScope} 在进入/退出系统作用域时调用 {@link #rebind()}。
 *
 * <p>没有注册（单元测试、H2 无绑定实现）时 {@link #rebind()} 是 no-op。</p>
 */
public final class TenantDatabaseBinding {

    private static volatile TenantDatabaseBinder binder;

    private TenantDatabaseBinding() {
    }

    public static void register(TenantDatabaseBinder value) {
        binder = value;
    }

    /** 测试隔离用：清掉注册。 */
    public static void clear() {
        binder = null;
    }

    static void rebind() {
        TenantDatabaseBinder current = binder;
        if (current != null) {
            current.rebindCurrentTransaction();
        }
    }
}
