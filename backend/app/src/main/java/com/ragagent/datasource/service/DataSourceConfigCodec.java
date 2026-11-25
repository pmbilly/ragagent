package com.ragagent.datasource.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.ConnectorException;
import com.ragagent.datasource.domain.connector.ConnectorRegistry;
import java.util.Objects;

/**
 * 数据源配置的解析、校验与等价判断：解析失败折叠、连接器真连校验、
 * 规范化 JSON 树深比较。
 *
 * <p>「配置等价」的口径只属于这里：字段集 {@code type} / {@code credentials} /
 * {@code resourceIds} / {@code settings}，<b>不含</b> {@code multimodal_enabled}。</p>
 */
public class DataSourceConfigCodec {

    private final ConnectorRegistry connectorRegistry;

    public DataSourceConfigCodec(ConnectorRegistry connectorRegistry) {
        this.connectorRegistry = connectorRegistry;
    }

    /**
     * 解析配置后交给连接器真连一次。
     *
     * <p>解析失败一律折叠成 {@code invalid configuration}（{@code DataSourceService.ERR_INVALID_CONFIG}）
     * ——把 JSON 解析器的原文漏给用户是没有意义的。</p>
     */
    void validateDataSourceConfig(DataSource ds) {
        Connector connector = connectorRegistry.get(ds.getType());
        DataSourceConfig config = parseConfigOrInvalid(ds);
        // ⚠️ 这里**允许** config 为 null 并原样传给连接器：
        // "空 config"（解析结果为 null）是把 null 递下去的，各连接器自己拒绝。
        // 把 null 提前折叠成 InvalidConfig 会改变**哪个**错误被暴露出来。
        connector.validate(config);
    }

    /**
     * 解析配置；<b>只有解析抛错</b>才折叠成 {@code invalid configuration}；空 config 回 {@code null}
     * 并继续往下传（调用方自己决定怎么处理 null）。
     */
    static DataSourceConfig parseConfigOrInvalid(DataSource ds) {
        try {
            return ds.parseConfig();
        } catch (RuntimeException e) {
            throw new ConnectorException.InvalidConfig();
        }
    }

    /**
     * 深比较两个配置：折成规范化 JSON 树再比。
     *
     * <p>字段集：{@code type} / {@code credentials} /
     * {@code resourceIds} / {@code settings}。<b>不含</b> {@code multimodal_enabled}
     * ——它在本方法被调用时两侧都还是零值（{@code @JsonIgnore}、从不落库、
     * 只在同步抓取前临时填）。</p>
     */
    static boolean configDeepEquals(DataSourceConfig a, DataSourceConfig b) {
        return Objects.equals(configTree(a), configTree(b));
    }

    static JsonNode configTree(DataSourceConfig cfg) {
        ObjectNode node = DataSourceService.MAPPER.createObjectNode();
        node.put("type", cfg.getType());
        node.set("credentials", DataSourceService.MAPPER.valueToTree(cfg.getCredentials()));
        node.set("resourceIds", DataSourceService.MAPPER.valueToTree(cfg.getResourceIds()));
        node.set("settings", DataSourceService.MAPPER.valueToTree(cfg.getSettings()));
        return node;
    }
}
