/**
 * mcp 域控制器的 HTTP 端点与协作类（2 个协作类）。

 * <p>本包控制器：{@code McpServiceController}（目录快照/使用说明/工具审批）、
 * {@code McpServiceAdminController}（CRUD 八端点）、{@code McpOAuthController}、
 * {@code McpCredentialsController}、{@code AgentToolApprovalController}；
 * 包私有协作类：{@code McpUsageInstructionsGenerator}（使用说明生成器）、
 * {@code McpControllerPresentation}（双控制器共享的无状态 HTTP 件）。它们是**表现层的一部分**，不是放错位置。</p>
 *
 * <p><b>判据与证据</b>（全仓核过）：controller 包里的 25 个非控制器文件 —— 21 个直接依赖
 * Web/MVC 类型（{@code org.springframework.web} / {@code jakarta.servlet} / {@code com.ragagent.framework.web}）；
 * 其余 4 个虽不依赖 Web 类型，但**引用控制器自身类型**（{@code KnowledgeQaController} /
 * {@code WikiRequestSupport}）⇒ 搬到 service 会造出
 * {@code service → controller} 的**真倒挂** ✗，比原问题更糟。故一律**保持原位** ✓（它们全部是
 * {@code package-private}，封装本就在 ✓）。迁动前按此判据复核，并同步测试。</p>
 */
package com.ragagent.mcp.controller;
