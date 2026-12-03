package com.ragagent.auth.dto.tenant;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/**
 * {@code POST /api/v1/tenants} 的成功响应：租户字段平铺，自动创建 API Key 时附带明文。
 *
 * <p>字段与 {@link TenantRowView} 一一对应；{@code apiKey} 仅在自动建 Key 成功时出现，
 * 无 Key 时省略（其余可空字段仍显式输出 null，保持既有线格式）。</p>
 */
@Schema(description = "创建租户响应；*Config / retrieverEngines / credentials 为任意 JSON 配置值")
public record TenantCreateRespVo(
        @Schema(type = "string") Long id,
        String name,
        String description,
        String status,
        Object retrieverEngines,
        String business,
        Long storageQuota,
        Long storageUsed,
        Object contextConfig,
        Object webSearchConfig,
        Object parserEngineConfig,
        Object credentials,
        Object storageEngineConfig,
        String defaultStorageBackendId,
        Object chatHistoryConfig,
        Object retrievalConfig,
        Object memoryConfig,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime deletedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String apiKey) {

    /** 从视图与可选 API Key 构造。 */
    public static TenantCreateRespVo from(TenantRowView view, String apiKey) {
        return new TenantCreateRespVo(
                view.getId(),
                view.getName(),
                view.getDescription(),
                view.getStatus(),
                view.getRetrieverEngines(),
                view.getBusiness(),
                view.getStorageQuota(),
                view.getStorageUsed(),
                view.getContextConfig(),
                view.getWebSearchConfig(),
                view.getParserEngineConfig(),
                view.getCredentials(),
                view.getStorageEngineConfig(),
                view.getDefaultStorageBackendId(),
                view.getChatHistoryConfig(),
                view.getRetrievalConfig(),
                view.getMemoryConfig(),
                view.getCreatedAt(),
                view.getUpdatedAt(),
                view.getDeletedAt(),
                apiKey);
    }
}
