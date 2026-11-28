package com.ragagent.websearch.controller.vo;

/** 连通性测试成功体：{@code {connected:true}}（失败体为 {@link WebSearchErrorBody}，仍 200）。 */
public record WebSearchTestRespVo(boolean connected) {
}
