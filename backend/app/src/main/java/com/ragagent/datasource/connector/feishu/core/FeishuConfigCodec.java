package com.ragagent.datasource.connector.feishu.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.connector.ConnectorException;
import com.ragagent.datasource.domain.connector.ConnectorHttp;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.jsonbind.ZeroTimeSerializer;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;

/**
 * 飞书配置与域值编码：配置解析、受支持文档类型、时间戳解析与零值归一。
 * 全部静态。
 */
public final class FeishuConfigCodec {

    private FeishuConfigCodec() {
    }

    /** 渠道标签（knowledge.source）。 */
    public static final String CHANNEL_FEISHU = "feishu";

    /** 云盘文档的独立渠道标签。 */
    public static final String CHANNEL_FEISHU_DRIVE = "feishu_drive";

    /** Lark 国际版云盘的渠道标签。 */
    public static final String CHANNEL_LARK_DRIVE = "lark_drive";

    /**
     * 从 {@code DataSourceConfig} 的
     * credentials 里解出飞书配置并校验。
     *
     * <p><b>{@code baseUrl} 刻意保留为显式覆写</b>：早在 lark 连接器存在之前就有
     * 数据源把 "feishu" 连接器指向 {@code open.larksuite.com}，那条路径必须继续可用；
     * 没配时用 region 自己的 host 填上，让下游拿到的是具体值。</p>
     *
     * @throws ConnectorException {@code "config is nil"} /
     *                            {@code "<type> appId and appSecret are required"} /
     *                            baseUrl 的 SSRF 拒绝
     */
        /** 凭据解析用的 mapper：容忍 credentials 里多出来的未知键。 */
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    public static FeishuConfig parseFeishuConfig(DataSourceConfig config, FeishuRegion region) {
        if (config == null) {
            throw new ConnectorException("config is nil");
        }

        FeishuConfig feishuConfig = new FeishuConfig();
        Map<String, Object> credentials = config.getCredentials();
        if (credentials != null) {
            try {
                FeishuConfig parsed = MAPPER.convertValue(credentials, FeishuConfig.class);
                if (parsed != null) {
                    feishuConfig = parsed;
                }
            } catch (IllegalArgumentException e) {
                throw new ConnectorException(
                        "parse " + region.connectorType() + " credentials: " + e.getMessage(), e);
            }
        }

        if (feishuConfig.getAppId().isEmpty() || feishuConfig.getAppSecret().isEmpty()) {
            throw new ConnectorException(
                    region.connectorType() + " appId and appSecret are required");
        }

        if (feishuConfig.getBaseUrl().isEmpty()) {
            feishuConfig.setBaseUrl(region.openBaseUrl());
        }

        // Timezone 是显示设置（多维表格日期渲染）而不是凭据，所以住在 Settings 里。
        // 空值由 resolveLocation 回落 GMT+8。
        if (feishuConfig.getTimezone().isEmpty() && config.getSettings() != null) {
            Object tz = config.getSettings().get("timezone");
            if (tz instanceof String s) {
                feishuConfig.setTimezone(s.trim());
            }
        }

        ConnectorHttp.validateConnectorBaseUrl(feishuConfig.resolveBaseUrl());
        return feishuConfig;
    }

    /**
     * 这个 obj_type 能不能同步。
     *
     * <p>mindnote 与 slides 没有内容读取 API，一律跳过（它们由
     * {@link FetchTally#skip} 计数，最终体现在汇总日志里）。</p>
     */
    public static boolean isSupportedDocType(String objType) {
        return switch (objType == null ? "" : objType) {
            case "docx", "doc", "sheet", "bitable", "file" -> true;
            default -> false;
        };
    }

    /**
     * 把飞书 unix 秒时间戳字符串转成时间。
     *
     * <p><b>空串/解析失败 → {@code null}</b>（表示未知），而 {@code "0"} 是<b>合法</b>的
     * （1970-01-01，不是未知）。需要把缺失时间落到零值哨兵的赋值处经 {@link #orZeroTime} 回落。</p>
     *
     * <p>时区用 JVM 默认。</p>
     */
    public static OffsetDateTime parseFeishuTimestamp(String ts) {
        if (ts == null || ts.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.ofInstant(
                    Instant.ofEpochSecond(Long.parseLong(ts)), ZoneId.systemDefault());
        } catch (NumberFormatException | DateTimeException e) {
            return null;
        }
    }

    /**
     * 缺失时间（{@code null}）回落到零值时间哨兵 {@code "0001-01-01T00:00:00Z"}。
     *
     * <p>合法的 {@code "0"} 时间戳仍解析为 1970-01-01 纪元，两者语义不同，不可混用。</p>
     */
    public static OffsetDateTime orZeroTime(OffsetDateTime v) {
        return v == null ? ZeroTimeSerializer.ZERO_DATE_TIME : v;
    }
}
