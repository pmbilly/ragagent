/**
 * 查询面（从 {@code service} 切出，按 命名）：检索与 span 读取。
 *
 * <p>成员：{@code KnowledgeSearchService}（跨 KB 检索主查询的编排）、{@code KnowledgeSpanService}
 * （span 视图）、{@code KnowledgeSpanAdapter}（对 span 端口的适配）。</p>
 *
 * <p><b>依赖方向</b>：{@code service.query → service} 单向边；span 的技术实现在
 * {@code task.span}，本包只按类型读取。</p>
 */
package com.ragagent.knowledge.service.query;
