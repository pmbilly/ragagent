package com.ragagent.auth.domain;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

/**
 * 字符串外部键 ↔ bigint 列的兼容 TypeHandler。
 *
 * <p>租户的 {@code default_storage_backend_id} 在 V1 中是 bigint，但 auth 域的对外模型
 * 仍以字符串 ID 表示（前端/既有 DTO）；本 TypeHandler 在写路径把十进制字符串绑定成
 * {@code BIGINT}，读路径仍以字符串返回，避免让整个 auth DTO/契约面跟着改类型。</p>
 */
@MappedTypes(String.class)
public class StringToLongTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter,
            JdbcType jdbcType) throws SQLException {
        String value = parameter == null ? "" : parameter.trim();
        if (value.isEmpty()) {
            ps.setNull(i, Types.BIGINT);
            return;
        }
        try {
            ps.setLong(i, Long.parseLong(value));
        } catch (NumberFormatException e) {
            // 非数字字符串（仅历史/测试夹具）按原样绑定，让数据库自行报类型错误。
            ps.setString(i, value);
        }
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
