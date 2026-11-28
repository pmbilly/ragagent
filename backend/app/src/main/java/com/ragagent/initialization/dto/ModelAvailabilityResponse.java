package com.ragagent.initialization.dto;

/** 连通性预检结果：{@code {available, message}}。 */
public record ModelAvailabilityResponse(boolean available, String message) {
}
