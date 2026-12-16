package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Mapper
public interface HostAccountCheckLogMapper extends BaseMapper<HostAccountCheckLog> {

    /**
     * 按 account_id + check_type 查历史 (倒序).
     * <p>
     * 走索引 {@code idx_account_type_time}.
     */
    @Select("""
            SELECT * FROM host_account_check_log
            WHERE account_id = #{accountId} AND check_type = #{checkType}
            ORDER BY check_time DESC
            LIMIT #{limit}
            """)
    List<HostAccountCheckLog> selectByAccountAndType(@Param("accountId") String accountId,
                                                      @Param("checkType") CheckType checkType,
                                                      @Param("limit") Integer limit);

    /**
     * 按 (accountId, checkType) 分页查询历史。
     * <p>
     * 命中现有索引 (account_id, check_type, check_time) — V1 schema 已建, 无需新索引.
     * dateFrom / dateTo 半开区间过滤 check_time (null = 不限制, 对齐 login-logs 的 dateFrom/dateTo 口径).
     * 配合 MyBatis-Plus IPage 完成 count + 分页.
     */
    @Select("""
            <script>
            SELECT * FROM host_account_check_log
            WHERE account_id = #{accountId} AND check_type = #{checkType}
            <if test="dateFrom != null">AND check_time &gt;= #{dateFrom}</if>
            <if test="dateTo != null">AND check_time &lt;= #{dateTo}</if>
            ORDER BY check_time DESC
            </script>
            """)
    IPage<HostAccountCheckLog> selectPageByAccountAndType(
            IPage<HostAccountCheckLog> page,
            @Param("accountId") String accountId,
            @Param("checkType") CheckType checkType,
            @Param("dateFrom") Instant dateFrom,
            @Param("dateTo") Instant dateTo);

    /**
     * 批量取每个账号<b>最近一条</b> {@code LOGIN_CHECK} 历史的 message (导出失败原因用).
     * <p>
     * 两段式: 内层按 account_id 分组取 MAX(check_time), 外层回表取该时刻的 message.
     * 刻意<b>不用窗口函数</b> (ROW_NUMBER): 不给部署环境的 MySQL 版本加 8.0+ 硬性要求,
     * 两段 JOIN 在 MySQL 5.7 / 8.0 上行为一致.
     * <p>
     * 同一秒多条历史 (极端并发) 会返回多行, 由 Service 层 {@code putIfAbsent} 去重
     * — message 语义是"最近一次失败的大致原因", 取哪一条都可接受, 不值得为此引入 tiebreak 复杂度.
     * <p>
     * 返回 Map 而非 record: 与 {@link #aggregateCheckStats} 同理由 — MyBatis 反射 record
     * 构造器按列序匹配太脆, Service 层显式取 {@code accountId} / {@code message} 两个 key.
     */
    @Select("""
            <script>
            SELECT l.account_id AS accountId, l.message AS message
            FROM host_account_check_log l
            INNER JOIN (
                SELECT account_id, MAX(check_time) AS max_time
                FROM host_account_check_log
                WHERE check_type = 'LOGIN_CHECK'
                <foreach collection="accountIds" item="id" open="AND account_id IN (" close=")" separator=",">
                    #{id}
                </foreach>
                GROUP BY account_id
            ) t ON l.account_id = t.account_id AND l.check_time = t.max_time
            WHERE l.check_type = 'LOGIN_CHECK'
            </script>
            """)
    List<Map<String, Object>> selectLatestLoginCheckMessages(@Param("accountIds") List<String> accountIds);

    /**
     * 批量取每个账号<b>最近一条</b> {@code EXPIRE_QUERY} 历史行 (临期页/清单页「查询失败」标注的数据源).
     * <p>
     * 与 {@link #selectLatestLoginCheckMessages} 同款两段式 (内层 MAX(check_time) 分组, 外层回表,
     * 刻意不用窗口函数 — MySQL 5.7 / 8.0 行为一致). 同一秒多条由 Service 层 {@code putIfAbsent} 去重.
     * <p>
     * 返回完整实体行: result=FAILED → 该账号当前 {@code password_expire_time} 是上次成功查询的旧值
     * (主机实况未知, 可能已过时); check_time 供前端 tooltip 展示最近一次查询的发生时间.
     * <p>
     * <b>空 accountIds 会产出非法 SQL (IN ())</b>, 调用方必须先判空 (同上款方法的隐含契约).
     */
    @Select("""
            <script>
            SELECT l.* FROM host_account_check_log l
            INNER JOIN (
                SELECT account_id, MAX(check_time) AS max_time
                FROM host_account_check_log
                WHERE check_type = 'EXPIRE_QUERY'
                <foreach collection="accountIds" item="id" open="AND account_id IN (" close=")" separator=",">
                    #{id}
                </foreach>
                GROUP BY account_id
            ) t ON l.account_id = t.account_id AND l.check_time = t.max_time
            WHERE l.check_type = 'EXPIRE_QUERY'
            </script>
            """)
    List<HostAccountCheckLog> selectLatestExpireQueryRows(@Param("accountIds") List<String> accountIds);

    /**
     * 按 hostId + 时间窗口聚合 SSH 检测统计.
     * <p>
     * 聚合 {@code check_type=LOGIN_CHECK} 的记录, 返回单行: total + success + failed +
     * 7 个 {@link io.github.alablan.stoneplus.ssh.core.FailureCategory} 分类计数.
     * <p>
     * SQL 路径:
     * <ul>
     *   <li>hostId 非空 → IN-list 子查询过滤 {@code host_account.host_id} 命中的账号</li>
     *   <li>hostId 为空 → 全平台聚合</li>
     *   <li>走索引 {@code idx_account_type_time} (account_id, check_type, check_time),
     *       时间窗口由 {@code check_time >= #{start}} 收窄</li>
     * </ul>
     * <p>
     * <strong>参数类型选择 String (而非 Instant)</strong>: MyBatis-Plus 对 Instant 参数默认
     * 走 {@code setObject(idx, instant, Types.TIMESTAMP)}, MySQL JDBC driver 按 session
     * timezone 解释 Instant 内部毫秒数; 与 UtcInstantTypeHandler 写入的 UTC 字符串字面量
     * 不在同一时区语义, 实测所有行被过滤掉 (0 行). Service 端预先按
     * {@code "yyyy-MM-dd HH:mm:ss"} 格式化成 UTC 字符串, 与列写入格式完全一致, 走
     * {@code setString} 路径避免隐式时区转换.
     * <p>
     * <strong>{@code <= #{end}} (而非 {@code < #{end}})</strong>: DATETIME 秒级精度下, log
     * 的 check_time 可能与 end 完全相等 (同一秒内插入), 严格小于会丢失整批 log.
     * <p>
     * 返回 Map 而非 record: MyBatis 反射 record 构造器按 SQL 列序匹配, 一旦字段顺序调整
     * 容易拿到错位的字段值; Map 让 Service 层显式组装 {@link io.github.alablan.stoneplus.host.dto.account.CheckStatsVO},
     * 字段映射 Java 端一目了然.
     * <p>
     * SUM 在 0 行匹配时返回 NULL, 调用方需 {@code null-safe} 处理. 7 个分类 alias 顺序与
     * {@code CheckStatsVO} 字段一一对应 (按业务严重度: danger → warning → info).
     */
    @Select("""
            SELECT
                COUNT(*) AS total_count,
                SUM(CASE WHEN last_check_result='SUCCESS' THEN 1 ELSE 0 END) AS success_count,
                SUM(CASE WHEN last_check_result='FAILED'  THEN 1 ELSE 0 END) AS failed_count,
                SUM(CASE WHEN last_check_category='AUTH_FAIL'              THEN 1 ELSE 0 END) AS auth_fail_count,
                SUM(CASE WHEN last_check_category='NETWORK_ERROR'          THEN 1 ELSE 0 END) AS network_error_count,
                SUM(CASE WHEN last_check_category='TOO_MANY_AUTH_FAILURES' THEN 1 ELSE 0 END) AS too_many_auth_failures_count,
                SUM(CASE WHEN last_check_category='PASSWORD_EXPIRED'       THEN 1 ELSE 0 END) AS password_expired_count,
                SUM(CASE WHEN last_check_category='CONNECT_TIMEOUT'        THEN 1 ELSE 0 END) AS connect_timeout_count,
                SUM(CASE WHEN last_check_category='COMMAND_TIMEOUT'        THEN 1 ELSE 0 END) AS command_timeout_count,
                SUM(CASE WHEN last_check_category='UNKNOWN'                THEN 1 ELSE 0 END) AS unknown_count
            FROM host_account
            WHERE (#{hostId} IS NULL OR host_id = #{hostId})
            """)
    Map<String, Object> aggregateCheckStats(@Param("hostId") String hostId);
}