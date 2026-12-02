/**
 * 数据源同步执行面：任务执行（{@code DataSourceSyncExecutor}）、结果落库
 * （{@code DataSourceSyncResultService}）、审计写入（{@code DataSourceSyncAuditWriter}）、
 * 发起人解析与条目写入。
 *
 * <p>队列消费入口与 CRUD 的分离在任务层推进；本包不持有 HTTP 面。</p>
 */
package com.ragagent.datasource.service.sync;
