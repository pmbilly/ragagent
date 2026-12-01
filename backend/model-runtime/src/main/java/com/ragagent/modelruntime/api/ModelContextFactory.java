package com.ragagent.modelruntime.api;

/** 每次模型请求创建独立上下文（实现由组合根提供）。 */
public interface ModelContextFactory {

    ModelContext create(boolean citationsEnabled);
}
