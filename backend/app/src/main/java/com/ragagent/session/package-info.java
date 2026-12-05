/**
 * 会话域：会话与消息读写（{@code conversation/}）、两条问答入口（知识库问答 / Agent 问答）、
 * SSE 流桥、附件（{@code attachment/}）与会话侧管线（{@code rag/}）。
 *
 * <p><b>种类</b>：产品能力<br>
 * <b>入口</b>：{@code KnowledgeQaController}、{@code SessionController}、{@code SessionStreamController}<br>
 * <b>对外契约面</b>：{@code SessionQaPort}、{@code EmbedSessionPort}<br>
 * <b>依赖</b>：{@code contract}、{@code platform}、{@code audit :: api}（预算告警审计）、{@code model-runtime}
 * （仅 modelcontext 终态边）。</p>
 *
 * <p>问答编排按入口形态分组在 {@code qa/}：{@code knowledge/}（知识库问答）、
 * {@code agent/}（Agent 问答）、{@code sse/}（流式组装）、{@code suggestion/}（消息建议）、
 * {@code tool/}（Agent 工具后端）与 {@code config/}（QA 装配）。对外只暴露 controller 的 HTTP 面
 * 与 session.api 的载荷端口；memory 蒸馏、问答管线往返都用载荷而非本域实体。</p>
 */
@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "agentmanagement :: api",
                "audit :: api",
                "agenttools :: api",
                "agenttools :: runtime",
                "auth :: api",
                "channel :: api",
                "customer :: api",
                "knowledge :: api",
                "knowledge :: wiki",
                "mcp :: api",
                "memory :: api",
                "storage :: api",
                "storage :: fileserve",
                "storage :: support",
                "websearch :: api"
        })
package com.ragagent.session;
