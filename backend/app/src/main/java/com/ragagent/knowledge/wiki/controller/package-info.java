/**
 * wiki 的 @RestController:页面 CRUD/修订/文件夹/索引/图谱/统计/问题端点(raw-JSON 对齐形态,契约换锚时整体重写为 DTO)。
 * <p><b>本包含控制器的「包私有协作类」</b>（{@code WikiActivityRecorder} / {@code WikiKbAccessGuard} / {@code WikiRequestBinder} / {@code WikiErrorMapper}（页面/文件夹/统计/维护已归位 {@code WikiPageController} / {@code WikiFolderController} / {@code WikiStatsController} / {@code WikiMaintenanceController}））：它们是**表现层的一部分**，不是放错位置。</p>
 *
 * <p><b>判据与证据</b>（全仓核过）：controller 包里的 25 个非控制器文件 —— 21 个直接依赖
 * Web/MVC 类型（{@code org.springframework.web} / {@code jakarta.servlet} / {@code com.ragagent.framework.web}）；
 * 其余 4 个虽不依赖 Web 类型，但**引用控制器自身类型**（{@code KnowledgeQaController} / {@code QaRequestBinder} /
 * {@code SessionStreamController}）⇒ 搬到 service 会造出
 * {@code service → controller} 的**真倒挂**✗，比原问题更糟。故一律**保持原位**✓（它们全部是
 * {@code package-private}，封装本就在 ✓）。若将来要迁：先按此判据复核，并同步搬迁测试。</p>
 * <p>注：{@code QaRequestBinder} / {@code QaAttachmentResolver} 与 QA 编排类已随阶段 5
 * 迁到 {@code com.ragagent.session.qa}；本段保留的是 的核对记录。</p>
 */
package com.ragagent.knowledge.wiki.controller;
