package com.ragagent.storage.dto;

import jakarta.validation.constraints.NotBlank;

/** 存储后端的创建/更新/测试请求体（name、provider 必填）。 */
public record StorageBackendRequest(
        @NotBlank String name,
        @NotBlank String provider,
        StorageConfig config,
        String status) {
}
