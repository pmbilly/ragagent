package com.ragagent.storage.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * {@code storage_backends.config} 的 jsonb ↔ {@link JsonNode} 映射。
 *
 * <p>读：原样 {@code getString} 后用宽松 mapper 解析（与旧 JDBC 仓储一致，不做 PG
 * 键序规范化模拟）；写：{@code setObject(..., Types.OTHER)} 交给服务端按 jsonb 强转。
 * 服务侧写入已先序列化为加密文本，INSERT/UPDATE 参数用
 * {@code JsonbRawStringTypeHandler}；本 handler 只承担结果映射。</p>
 */
public class StorageConfigJsonNodeTypeHandler extends BaseTypeHandler<JsonNode> {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, JsonNode parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setObject(i, parameter.toString(), Types.OTHER);
    }

    @Override
    public JsonNode getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parse(rs.getString(columnName));
    }

    @Override
    public JsonNode getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parse(rs.getString(columnIndex));
    }

    @Override
    public JsonNode getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parse(cs.getString(columnIndex));
    }

    private static JsonNode parse(String raw) throws SQLException {
        if (raw == null) {
            return null;
        }
        try {
            return MAPPER.readTree(raw);
        } catch (Exception e) {
            throw new SQLException("parse storage backend config failed", e);
        }
    }
}
