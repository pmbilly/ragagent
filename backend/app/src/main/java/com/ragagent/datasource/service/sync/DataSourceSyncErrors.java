package com.ragagent.datasource.service.sync;

/**
 * 同步路径的哨兵文案（跨 CRUD 与执行面的错误原文）。
 */
public final class DataSourceSyncErrors {

    /** 禁止更换知识库的哨兵 message。 */
    public static final String ERR_KB_CHANGE_FORBIDDEN = "changing knowledge base is not allowed";

    private DataSourceSyncErrors() {
    }
}
