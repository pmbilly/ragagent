package com.ragagent.storage.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 连通性测试结果（200 业务结果）：成功只有 connected；失败附清洗后的 error。 */
public record StorageConnectionTestResponse(
        boolean connected,
        @JsonInclude(JsonInclude.Include.NON_NULL) String error) {

    public static StorageConnectionTestResponse ok() {
        return new StorageConnectionTestResponse(true, null);
    }

    public static StorageConnectionTestResponse failure(String error) {
        return new StorageConnectionTestResponse(false, error);
    }
}
