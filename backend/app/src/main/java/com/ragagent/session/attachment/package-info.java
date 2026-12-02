/**
 * 会话附件：临时文档的落盘、解析、提示词渲染与生命周期，以及附件提示词/管线视图形状。
 *
 * <p>依赖 {@code contract}、{@code platform}、会话仓储；对上层暴露
 * {@code TemporaryDocumentService}、{@code AttachmentFileStore}、
 * {@code MessageAttachmentsPrompt} 与 {@code PipelineMessageAttachmentView}。</p>
 */
package com.ragagent.session.attachment;
