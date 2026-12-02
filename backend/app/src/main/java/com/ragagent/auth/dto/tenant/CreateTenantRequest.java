package com.ragagent.auth.dto.tenant;

import com.ragagent.framework.web.CodePointLength;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * {@code POST /api/v1/tenants} 的请求体。
 *
 * <p>只承载调用方可配置的字段：主键、状态、存储用量、默认存储后端与时间戳均由服务端
 * 生成，不接受客户端绑定。JSONB 配置字段保持动态值（对象/数组/标量）。</p>
 */
@Schema(description = "创建租户请求；业务字段之外，retrieverEngines / *Config / credentials 为任意 JSON 配置值")
public record CreateTenantRequest(
        @NotBlank
        @CodePointLength(max = 128)
        String name,

        @CodePointLength(max = 512)
        String description,

        Long storageQuota,
        String business,
        Object retrieverEngines,
        Object contextConfig,
        Object webSearchConfig,
        Object parserEngineConfig,
        Object credentials,
        Object storageEngineConfig,
        Object chatHistoryConfig,
        Object retrievalConfig,
        Object memoryConfig) {
}
