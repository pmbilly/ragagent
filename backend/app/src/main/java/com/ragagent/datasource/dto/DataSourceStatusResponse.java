package com.ragagent.datasource.dto;

/** 固定结构 {@code {"status":"..."}}（validate / pause / resume）。 */
public record DataSourceStatusResponse(String status) {
}
