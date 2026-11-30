package com.ragagent.modelruntime.api;

/** 系统设置面：运行时调整进程级默认并发上限（无需重启）。 */
public interface MaxConcurrencySettingPort {

    /** 非正值关闭默认值（自带上限的模型仍按自身上限生效）。 */
    void setGlobalLimit(int limit);
}
