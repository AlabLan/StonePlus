package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.ResetExpiryLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

/**
 * reset_expiry_log 表 Mapper.
 * <p>
 * 自定义查询仅 {@link #selectPageByAccount} (按账号分页), 写操作复用 BaseMapper.insert.
 *
 * @author Yanglf
 */
@Mapper
public interface ResetExpiryLogMapper extends BaseMapper<ResetExpiryLog> {

    /**
     * 按 account_id 分页查询 (倒序).
     * <p>
     * 命中索引 {@code idx_account_time (account_id, create_time DESC)} —
     * V4 schema 已建, 无需新索引.
     * <p>
     * dateFrom / dateTo 半开区间过滤 create_time (null = 不限制, 对齐 login-logs 口径).
     * 配合 MyBatis-Plus IPage 完成 count + 翻页.
     */
    @Select("""
            <script>
            SELECT * FROM reset_expiry_log
            WHERE account_id = #{accountId}
            <if test="dateFrom != null">AND create_time &gt;= #{dateFrom}</if>
            <if test="dateTo != null">AND create_time &lt;= #{dateTo}</if>
            ORDER BY create_time DESC
            </script>
            """)
    IPage<ResetExpiryLog> selectPageByAccount(IPage<ResetExpiryLog> page,
                                              @Param("accountId") String accountId,
                                              @Param("dateFrom") Instant dateFrom,
                                              @Param("dateTo") Instant dateTo);
}