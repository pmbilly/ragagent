/**
 * 文档用例面：文档删除回收，以及创建/查询主路径。
 *
 * <p><b>当前成员</b>：{@code KnowledgeRecycleService}——单条/批量/KB 清空的统一回收用例，
 * 库内软删在事务内、物理资源在提交后清理。本包与 {@code service.base} /
 * {@code service.management} 保持单向依赖，不反向引用门面。</p>
 */
package com.ragagent.knowledge.service.document;
