package io.github.alablan.stoneplus.common.handler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * {@link Instant} ↔ {@code DATETIME} 桥接, 显式 UTC 字符串字面量.
 *
 * <h2>设计目标</h2>
 * <ul>
 *     <li>写入: {@link Instant} 按 {@code "yyyy-MM-dd HH:mm:ss"} 格式化成 UTC 字符串, 通过
 *     {@code setString(...)} 写入 {@code DATETIME} 列. DB 里存的就是 UTC 时刻字面量.</li>
 *     <li>读出: {@code DATETIME} 列按 {@code getString(...)} 读出, 同样按 UTC 解析回 {@link Instant}.</li>
 *     <li><strong>时区 100% 由 Java 端控制</strong>, 不依赖 DB session 时区 / JDBC connectionTimeZone 参数.</li>
 * </ul>
 *
 * <h2>精度</h2>
 * 秒级 ({@code yyyy-MM-dd HH:mm:ss}). 配合 MySQL {@code DATETIME} 默认 0 位小数, 存储精度 = 1 秒.
 * 若未来需要毫秒精度, 需把列改为 {@code DATETIME(3)} 并扩展本类.
 *
 * <h2>适配数据库</h2>
 * 任何接受字符串字面量的 {@code DATETIME} 兼容方言 (MySQL / MariaDB / PostgreSQL `timestamp`
 * 字符串形式).
 *
 * @author Yanglf
 */
@MappedTypes(Instant.class)
@MappedJdbcTypes(value = JdbcType.TIMESTAMP, includeNullJdbcType = true)
public class UtcInstantTypeHandler extends BaseTypeHandler<Instant> {

    /** 秒级 UTC 字符串格式. */
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Instant instant, JdbcType jdbcType)
            throws SQLException {
        // 强制以 UTC 解释 Instant, 写字符串字面量到 DATETIME
        String value = FMT.format(LocalDateTime.ofInstant(instant, ZoneOffset.UTC));
        ps.setString(i, value);
    }

    @Override
    public Instant getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parse(rs.getString(columnName));
    }

    @Override
    public Instant getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parse(rs.getString(columnIndex));
    }

    @Override
    public Instant getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parse(cs.getString(columnIndex));
    }

    /**
     * DATETIME 字面量按 UTC 解释回 {@link Instant}.
     */
    private static Instant parse(String s) {
        if (s == null || s.isBlank()) return null;
        return LocalDateTime.parse(s.trim(), FMT).toInstant(ZoneOffset.UTC);
    }
}
