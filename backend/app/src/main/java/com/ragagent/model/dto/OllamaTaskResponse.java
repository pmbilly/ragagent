package com.ragagent.model.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 下载任务行；endTime 仅在任务结束时出现。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OllamaTaskResponse(
        String id,
        String modelName,
        String status,
        double progress,
        String message,
        String startTime,
        String endTime) {
}
