/**
 * 知识库问答（NORMAL 模式）簇。
 *
 * <p>门面 {@code SessionKnowledgeQaService} 只保留入口签名与请求级上下文属主
 * （{@code SessionLookupScope} 标记、取消探针 ThreadLocal 与清理时机）；执行计划装配、
 * Pipeline 事件循环与无 LLM 搜索流分别由 {@code QaExecutionPlanAssembler} /
 * {@code QaPipelineRunner} / {@code QaKnowledgeSearchExecutor} 承担。</p>
 */
package com.ragagent.session.qa.knowledge;
