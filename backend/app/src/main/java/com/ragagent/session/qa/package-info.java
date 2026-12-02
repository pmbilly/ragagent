/**
 * QA 轮的编排簇。
 *
 * <p>{@code QaRequestParser}（请求解析）/ {@code QaSseOrchestrator}（SSE 编排）/
 * {@code QaTurnExecutor}（整轮执行）/ {@code QaTurnFinalizer}（收尾落库），以及协作件
 * {@code QaRequestBinder}（请求体绑定）/ {@code QaAttachmentResolver}（附件解析）；
 * 共享小工具在 {@code QaTurnSteps}（含 {@code ParsedRequest} / {@code DataUrlDecoder}）。</p>
 *
 * <p>按入口形态分出的子包：{@code knowledge/}（知识库问答）、{@code agent/}（Agent 问答）、
 * {@code sse/}（流式组装）、{@code suggestion/}（消息建议）、{@code tool/}（Agent 工具后端）
 * 与 {@code config/}（装配）。控制器只做协议适配，不再持有编排逻辑。</p>
 */
package com.ragagent.session.qa;
