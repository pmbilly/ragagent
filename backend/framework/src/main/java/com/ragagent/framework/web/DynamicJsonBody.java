package com.ragagent.framework.web;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.jsonbind.JsonMappers;

/**
 * 动态 JSON 载荷的类型化信封（协议动态叶子）：序列化/反序列化都按 {@code @JsonValue}
 * 直出原始 JSON，线格式与裸 {@code JsonNode}/{@code Map} 逐字相同。
 *
 * <p>用于「形状由数据或 key 决定」的端点（租户 KV、知识库初始化配置、文件夹树、
 * 解析阶段/跨度视图、MCP 更新补丁）。控制器签名不再暴露 {@code JsonNode} /
 * {@code Map<String,Object>}，但不会改变响应体。</p>
 */
public final class DynamicJsonBody {

    private final JsonNode value;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public DynamicJsonBody(JsonNode value) {
        this.value = value;
    }

    /** {@code JsonNode} 直用；其他对象经统一 mapper 转树。 */
    public static DynamicJsonBody of(Object value) {
        if (value instanceof JsonNode node) {
            return new DynamicJsonBody(node);
        }
        return new DynamicJsonBody(JsonMappers.toJsonNode(value));
    }

    @JsonValue
    public JsonNode value() {
        return value;
    }
}
