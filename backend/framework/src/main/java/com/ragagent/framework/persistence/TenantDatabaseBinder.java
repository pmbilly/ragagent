package com.ragagent.framework.persistence;

/**
 * 把当前 {@link TenantDatabaseScope} 写进已借出的数据库连接。
 *
 * <p>租户感知 DataSource 只在借出连接时绑定一次；Spring 事务中连接早已绑定，
 * 进入/退出系统作用域时必须由本接口在**当前事务连接**上重绑（事务内用
 * {@code set_config(..., true)}，事务外无连接可重绑，借出时自会绑定）。</p>
 */
public interface TenantDatabaseBinder {

    /** 若当前线程有已绑定的事务连接，立即重绑；无事务时静默返回。 */
    void rebindCurrentTransaction();
}
