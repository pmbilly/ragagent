package com.ragagent.storage.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code POST /api/v1/storage/engine-check} 的请求体。
 *
 * <p>外层 {@code provider} 固定；具体引擎配置以**引擎名为键**内嵌（如
 * {@code {"provider":"minio","minio":{...}}}），属部署/第三方动态参数，保留为 Map。</p>
 */
@Schema(description = "存储引擎连通性检测；provider 之外的键为对应引擎的配置对象")
public class StorageEngineCheckRequest {

    @NotBlank
    private String provider;

    private final Map<String, Object> engineConfigs = new LinkedHashMap<>();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    @JsonAnySetter
    public void putEngineConfig(String name, Object value) {
        engineConfigs.put(name, value);
    }

    /** 取指定引擎的配置对象；缺失或非对象 → null（与旧解析一致）。 */
    @JsonIgnore
    @SuppressWarnings("unchecked")
    public Map<String, Object> configOf(String engine) {
        Object value = engineConfigs.get(engine);
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}
