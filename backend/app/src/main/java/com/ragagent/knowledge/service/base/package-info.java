/**
 * 知识库（KB）用例面：命令、查询与模型/向量/存储绑定。
 *
 * <p><b>成员</b>：{@code KnowledgeBaseCommandService}（创建/更新/删除/置顶/provision）、
 * {@code KnowledgeBaseQueryService}（详情/列表/计数/读侧访问判定）、
 * {@code KnowledgeBaseBindingService}（默认值链与向量库绑定校验）。</p>
 *
 * <p><b>依赖方向</b>：本包只向下依赖 repository / document 回收用例 / framework / storage /
 * retrieval；不依赖 {@code service.management}。</p>
 */
package com.ragagent.knowledge.service.base;
