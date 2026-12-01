/**
 * 模型运行时对外契约：聊天/嵌入/重排/VLM/ASR 客户端、模型行视图、运行时端口、
 * 模型上下文（{@code ModelContext}/{@code ModelContextFactory}/{@code ModelContextStream}）。
 *
 * <p>含少量公共支持子包：{@code api.provider}（厂商元数据）、{@code api.prompt}（提示词指纹）。</p>
 */
package com.ragagent.modelruntime.api;
