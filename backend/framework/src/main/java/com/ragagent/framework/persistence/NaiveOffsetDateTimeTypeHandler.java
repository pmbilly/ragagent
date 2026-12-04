package com.ragagent.framework.persistence;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

/**
 * OffsetDateTime 处理器：优先按 timestamptz 读写，naive（TIMESTAMP WITHOUT TIME ZONE）
 * 列在驱动返回 OffsetDateTime 失败时回退为「按 UTC 解释」。
 *
 * <p>写入直接绑定带 offset 的值（timestamptz 列保留真实瞬间）；读取先取 OffsetDateTime，
 * 取不到再取 LocalDateTime——PG 拒绝 timestamptz→LocalDateTime 的隐式转换，
 * 只按 LocalDateTime 读会让 timestamptz 列整表读失败。</p>
 */
@MappedTypes(OffsetDateTime.class)
public class NaiveOffsetDateTimeTypeHandler extends BaseTypeHandler<OffsetDateTime> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, OffsetDateTime value,
            JdbcType jdbcType) throws SQLException {
        ps.setObject(i, value);
    }

    @Override
    public OffsetDateTime getNullableResult(ResultSet rs, String columnName) throws SQLException {
        try {
            return rs.getObject(columnName, OffsetDateTime.class);
        } catch (SQLException e) {
            LocalDateTime local = rs.getObject(columnName, LocalDateTime.class);
            return local == null ? null : local.atOffset(ZoneOffset.UTC);
        }
    }

    @Override
    public OffsetDateTime getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        try {
            return rs.getObject(columnIndex, OffsetDateTime.class);
        } catch (SQLException e) {
            LocalDateTime local = rs.getObject(columnIndex, LocalDateTime.class);
            return local == null ? null : local.atOffset(ZoneOffset.UTC);
        }
    }

    @Override
    public OffsetDateTime getNullableResult(CallableStatement cs, int columnIndex)
            throws SQLException {
        try {
            return cs.getObject(columnIndex, OffsetDateTime.class);
        } catch (SQLException e) {
            LocalDateTime local = cs.getObject(columnIndex, LocalDateTime.class);
            return local == null ? null : local.atOffset(ZoneOffset.UTC);
        }
    }
}
