package com.ragagent.modelruntime.api;

/**
 * 模型行视图：挑模型（id/name/type）与造运行时配置（source/parameters）所需的最小字段集。
 *
 * <p>既是目录 SPI 的返回值，也被 {@link ModelRuntime} 等 API 类型引用——放 api 包避免
 * api ⇄ spi 包环。</p>
 *
 * @param defaultModel 是否为默认模型（实体 {@code isDefault}）
 * @param parameters   行上的参数（非 null；实体侧 getter 已做空归一）
 */
public record ModelRowView(String id, String name, String type, String source, String status,
                           boolean defaultModel, ModelParameters parameters) {
}
