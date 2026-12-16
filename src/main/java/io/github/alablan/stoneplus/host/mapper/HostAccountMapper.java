package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Mapper
public interface HostAccountMapper extends BaseMapper<HostAccount> {

    /** 通过 (ip, username) 查找 - SSH 框架主入口, 命中唯一键 uk_ip_user */
    @Select("SELECT * FROM host_account WHERE ip = #{ip} AND username = #{username} LIMIT 1")
    HostAccount selectByIpAndUsername(@Param("ip") String ip, @Param("username") String username);

    /** 列出某 host 下所有账号 */
    @Select("SELECT * FROM host_account WHERE host_id = #{hostId}")
    List<HostAccount> selectByHostId(@Param("hostId") String hostId);

    /** 列出某 host 下指定 account_type 的账号 */
    @Select("SELECT * FROM host_account WHERE host_id = #{hostId} AND account_type = #{type}")
    List<HostAccount> selectByHostIdAndType(@Param("hostId") String hostId, @Param("type") AccountType type);

    /** 按 hostId 列表 + username 批量查 */
    @Select("""
            <script>
            SELECT * FROM host_account WHERE host_id IN
            <foreach collection="hostIds" item="hid" open="(" close=")" separator=",">
                #{hid}
            </foreach>
            AND username = #{username}
            </script>
            """)
    List<HostAccount> selectByHostIdsAndUsername(@Param("hostIds") List<String> hostIds,
                                                  @Param("username") String username);

    /** 按 hostId 列表 + account_type 批量查 */
    @Select("""
            <script>
            SELECT * FROM host_account WHERE host_id IN
            <foreach collection="hostIds" item="hid" open="(" close=")" separator=",">
                #{hid}
            </foreach>
            AND account_type = #{type}
            </script>
            """)
    List<HostAccount> selectByHostIdsAndType(@Param("hostIds") List<String> hostIds,
                                              @Param("type") AccountType type);

    /** 列出所有启用 host (status=UNVERIFIED 或 VERIFIED) 下的所有账号 */
    @Select("""
            SELECT a.* FROM host_account a
            INNER JOIN host h ON h.id = a.host_id
            WHERE h.status IN (0, 1)
            """)
    List<HostAccount> selectEnabledAccounts();

    /**
     * 列出"可检查" host (status=UNVERIFIED / VERIFIED / FAILED) 下的所有账号 — 排除 DISABLED.
     * <p>
     * 与 {@link #selectEnabledAccounts} 的区别: 本方法包含 FAILED host 下的账号.
     * FAILED 表示最近资产采集失败, 不应阻止账号登录检测; 登录检测本身也可用于诊断失败原因.
     * <p>
     * 用于 {@code POST /accounts/check-all} 全量检查入口.
     */
    @Select("""
            SELECT a.* FROM host_account a
            INNER JOIN host h ON h.id = a.host_id
            WHERE h.status IN ('UNVERIFIED', 'VERIFIED', 'FAILED')
            """)
    List<HostAccount> selectCheckableAccounts();

    /**
     * 列出最近一次 SSH 校验失败的账号 (导出专用).
     * <p>
     * 只取 {@code last_check_result = 'FAILED'} — "未校验" (NULL) 与成功账号不在导出范围.
     * 主机名由 Service 层按 hostId 批量补齐 (与 {@code AccountController.toPageVO} 同模式),
     * 不在此 JOIN, 保持返回类型为纯实体.
     */
    @Select("SELECT * FROM host_account WHERE last_check_result = 'FAILED' ORDER BY ip, username")
    List<HostAccount> selectFailedAccounts();

    /** 列出最近一次 SSH 校验成功的账号 (导出专用) — last_check_result = 'SUCCESS'. */
    @Select("SELECT * FROM host_account WHERE last_check_result = 'SUCCESS' ORDER BY ip, username")
    List<HostAccount> selectSuccessAccounts();

    /** 列出全部账号 (导出专用) — 含未校验 (last_check_result IS NULL), 排序与另两条对齐. */
    @Select("SELECT * FROM host_account ORDER BY ip, username")
    List<HostAccount> selectAllAccounts();

    /** 更新密码 (加密后) */
    @Update("UPDATE host_account SET password = #{newPassword}, update_time = #{updateTime} WHERE id = #{id}")
    int updatePassword(@Param("id") String id, @Param("newPassword") String newPassword,
                       @Param("updateTime") Instant updateTime);

    /** 更新密码过期时间 */
    @Update("UPDATE host_account SET password_expire_time = #{expireTime}, update_time = #{updateTime} WHERE id = #{id}")
    int updatePasswordExpireTime(@Param("id") String id, @Param("expireTime") Instant expireTime,
                                 @Param("updateTime") Instant updateTime);

    /**
     * 清除 password_expire_pending 标记 (设为 0), 不动 password_expire_time.
     * <p>
     * 用于 getExpireTime 成功后表示"过期时间已确认"; 不与 {@link #updatePasswordExpireTime}
     * 合并的原因是: never 路径下 expireTime=NULL, 但仍需清 pending (语义: 已确认是 never,
     * 不再需要重试). 两个方法职责独立, 调用方按需组合.
     */
    @Update("UPDATE host_account SET password_expire_pending = 0, update_time = #{updateTime} WHERE id = #{id}")
    int clearExpirePending(@Param("id") String id, @Param("updateTime") Instant updateTime);

    /**
     * 显式设置 password_expire_pending 标记.
     * <p>
     * 与 {@link #clearExpirePending} 配套: 主要供测试场景造数据 (导入流程后默认 pending=1
     * 已被 verify, 但单测需要从默认 0 状态回到 pending=1 来验证 recordFailure 不污染).
     * 生产路径只走 {@link #clearExpirePending}, 不需要此 setter.
     */
    @Update("UPDATE host_account SET password_expire_pending = #{pending}, update_time = #{updateTime} WHERE id = #{id}")
    int setExpirePending(@Param("id") String id, @Param("pending") boolean pending,
                         @Param("updateTime") Instant updateTime);

    /**
     * changePassword op 成功回写 (SPEC_CHANGE_PASSWORD §2.2): 平台密文 + 过期时间三态
     * + 最近校验<b>回到待验证</b>.
     * <p>
     * <b>为什么必须是手写 SQL 而不是 {@code updateById}</b>: 过期时间是三态,
     * "已确认永不过期" 要写 {@code password_expire_time = NULL}; 最近校验三列同样要写 NULL
     * —— MyBatis-Plus 默认 {@code updateStrategy=NOT_NULL}, setNull 根本不会进 SET 子句
     * (静默不生效). 这里显式写, null 也是有效值, 语义由调用方保证.
     * <p>
     * <b>为什么成功反而清空 last_check_*（2026-09-17 用户实测定稿）</b>: chpasswd 写 shadow
     * 成功 ≠ 登录验证通过 —— nologin / PasswordAuthentication no / shell 受限的账号,
     * shadow 照样被改而登录路径依旧不通. 把 {@code last_check_result} 记成 SUCCESS 会把
     * "凭据已轮换" 夸大成 "校验通过", 高估了证据强度. 改密成功后账号回到<b>待验证</b>
     * (result/time/category 三列全 NULL, 与从未校验过同态), 由 checkSsh 用已同步的新密码
     * 闭环 —— 那才是真正的登录验证. 失败/矛盾态则根本不会走到本方法 (状态保持不变).
     * <p>
     * 三态口径 (调用方负责, 见 {@code HostAccountServiceImpl#applyHostChangePasswordSuccess}):
     * <ul>
     *   <li>回查成功 → expireTime = 回查值 (never 时为 NULL) + pending = false</li>
     *   <li>回查失败 → expireTime = <b>当前值原样回填</b> + pending = true
     *       (本方法一定会写这一列, 传 null 会把"有值"误清成"永不过期")</li>
     * </ul>
     */
    @Update("UPDATE host_account SET password = #{password}, password_expire_time = #{expireTime}, "
            + "password_expire_pending = #{pending}, "
            + "last_check_time = NULL, last_check_result = NULL, last_check_category = NULL, "
            + "update_time = #{updateTime} WHERE id = #{id}")
    int applyChangePasswordSuccess(@Param("id") String id,
                                   @Param("password") String password,
                                   @Param("expireTime") Instant expireTime,
                                   @Param("pending") boolean pending,
                                   @Param("updateTime") Instant updateTime);

    /**
     * 更新 checkSsh 结果 (最近一次 SSH 登录校验).
     * <p>
     * {@code category} 为 {@code null} 时 MyBatis-Plus 通过 {@code FailureCategory.@EnumValue}
     * 写 NULL; 非空时取枚举 {@code name()} 字符串.
     */
    @Update("UPDATE host_account SET last_check_time = #{checkTime}, last_check_result = #{result}, last_check_category = #{category}, update_time = #{updateTime} WHERE id = #{id}")
    int updateCheckResult(@Param("id") String id,
                          @Param("checkTime") Instant checkTime,
                          @Param("result") CheckResult result,
                          @Param("category") FailureCategory category,
                          @Param("updateTime") Instant updateTime);

    /** 按 hostId 真删所有账号 - 业务层 cascade 调用 */
    @Delete("DELETE FROM host_account WHERE host_id = #{hostId}")
    int deleteByHostId(@Param("hostId") String hostId);

    // ============== 工作台聚合 ==============

    /** 工作台: 按账号类型分组计数 (account_type 为 name 字符串) */
    @Select("SELECT account_type AS k, COUNT(*) AS c FROM host_account GROUP BY account_type")
    List<KeyCount> countGroupByType();

    /**
     * 工作台: 临期分桶 (按 password_expire_time 快照, NULL 排除).
     * <p>
     * 四桶互斥:
     * <ul>
     *   <li>{@code stale} = 快照已过期 (&lt; now) 但<b>快照不可信</b>: 最近 SSH 校验报 AUTH_FAIL
     *       (密码被外部改动) 或最近一次 EXPIRE_QUERY 失败 —— 旧日期是改密前的快照, "已过期"可能是假象</li>
     *   <li>{@code expired} = 快照已过期且可信 (与工作台列表页 D9「已过期」断言同义)</li>
     *   <li>{@code within7d} = 7 天内 (now ~ now+7d); {@code within30d} = 7~30 天</li>
     * </ul>
     * <p>不可信判定与前端 {@code utils/accountRisk.ts#isSnapshotUnreliable} / 列表页 D9 同口径:
     * {@code last_check_category='AUTH_FAIL'} 或 最近 EXPIRE_QUERY 的 result='FAILED'。
     * "最近一条"用 {@code NOT EXISTS 更新的成功查询} 表达 (等价 MAX(check_time) 分组, 同秒多条也不误判)。
     * PASSWORD_EXPIRED 不计入 stale —— 那是主机实测真实过期, 与快照吻合。
     * <p><b>坑</b>: last_check_category 为 NULL 时 {@code NULL = 'AUTH_FAIL'} 结果是 NULL 非 FALSE,
     * 会让 {@code NOT(...)} 得 NULL 使 expired 桶漏算 → 必须 COALESCE 成空串再比。
     * <p>时间参数传 "yyyy-MM-dd HH:mm:ss" UTC 字符串 (同 {@code HostMapper.countCreatedByDay} 约定).
     * SUM 在 0 行匹配时返回 NULL, 调用方需 null-safe.
     */
    @Select("""
            SELECT
                SUM(CASE WHEN a.password_expire_time < #{nowUtc} AND (
                        COALESCE(a.last_check_category, '') = 'AUTH_FAIL'
                        OR EXISTS (
                            SELECT 1 FROM host_account_check_log l
                            WHERE l.account_id = a.id AND l.check_type = 'EXPIRE_QUERY'
                              AND l.result = 'FAILED'
                              AND NOT EXISTS (
                                  SELECT 1 FROM host_account_check_log l2
                                  WHERE l2.account_id = l.account_id AND l2.check_type = 'EXPIRE_QUERY'
                                    AND l2.result = 'SUCCESS' AND l2.check_time > l.check_time
                              )
                        )
                    ) THEN 1 ELSE 0 END) AS stale,
                SUM(CASE WHEN a.password_expire_time < #{nowUtc} AND NOT (
                        COALESCE(a.last_check_category, '') = 'AUTH_FAIL'
                        OR EXISTS (
                            SELECT 1 FROM host_account_check_log l
                            WHERE l.account_id = a.id AND l.check_type = 'EXPIRE_QUERY'
                              AND l.result = 'FAILED'
                              AND NOT EXISTS (
                                  SELECT 1 FROM host_account_check_log l2
                                  WHERE l2.account_id = l.account_id AND l2.check_type = 'EXPIRE_QUERY'
                                    AND l2.result = 'SUCCESS' AND l2.check_time > l.check_time
                              )
                        )
                    ) THEN 1 ELSE 0 END) AS expired,
                SUM(CASE WHEN a.password_expire_time >= #{nowUtc} AND a.password_expire_time < #{plus7dUtc} THEN 1 ELSE 0 END) AS within7d,
                SUM(CASE WHEN a.password_expire_time >= #{plus7dUtc} AND a.password_expire_time < #{plus30dUtc} THEN 1 ELSE 0 END) AS within30d
            FROM host_account a
            WHERE a.password_expire_time IS NOT NULL
            """)
    Map<String, Object> countExpiryBuckets(@Param("nowUtc") String nowUtc,
                                           @Param("plus7dUtc") String plus7dUtc,
                                           @Param("plus30dUtc") String plus30dUtc);

    /** 工作台: 按主机 IP 聚合账号数 Top N (走冗余 ip 列, 免 JOIN) */
    @Select("SELECT ip AS k, COUNT(*) AS c FROM host_account GROUP BY ip ORDER BY c DESC LIMIT #{limit}")
    List<KeyCount> countTopByHostIp(@Param("limit") int limit);

    /** 通用 (key, count) 投影 */
    record KeyCount(String k, long c) {
    }
}