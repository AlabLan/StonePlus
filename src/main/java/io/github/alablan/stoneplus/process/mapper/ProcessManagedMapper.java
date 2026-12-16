package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * {@link ProcessManaged} Mapper.
 * <p>
 * BaseMapper CRUD + 唯一性校验自定义方法 (与 {@code HostMapper.selectByIp} 同模式).
 *
 * @author Yanglf
 */
@Mapper
public interface ProcessManagedMapper extends BaseMapper<ProcessManaged> {

    /**
     * 按 (host_id, account_id, name) 查唯一性 (DB 唯一键 {@code uk_host_account_name} 兜底前的快速路径).
     * <p>
     * 服务名唯一域 = 同主机同 SSH 账号 (V26 起; account_id 经 uk_ip_user 唯一且强绑定 host,
     * 即以 IP+用户名区分 — 一台机器不同用户跑同名实例合法).
     * <p>
     * 返回值:
     * <ul>
     *     <li>{@code null} — 不存在, 可建</li>
     *     <li>非 null — 同 host 同账号下同名纳管已存在</li>
     * </ul>
     */
    @Select("""
            SELECT * FROM process_managed
            WHERE host_id = #{hostId} AND account_id = #{accountId} AND name = #{name}
            LIMIT 1
            """)
    ProcessManaged selectByHostIdAccountIdAndName(@Param("hostId") String hostId,
                                                  @Param("accountId") String accountId,
                                                  @Param("name") String name);

    /**
     * 按 (host_id, account_id, deploy_path) 查唯一性 (DB 唯一键
     * {@code uk_host_account_deploy_path} 兜底前的快速路径, V31).
     * <p>
     * deploy_path 是实例物理身份的一部分 (与 hostId / accountId 同类): 一个部署目录下
     * 只纳管一个服务, 否则启动命令 cd / 特征匹配 / 后续发布定位都会串。
     * <p>
     * 返回值: {@code null} — 不存在, 可建; 非 null — 同 host 同账号下同路径纳管已存在。
     */
    @Select("""
            SELECT * FROM process_managed
            WHERE host_id = #{hostId} AND account_id = #{accountId} AND deploy_path = #{deployPath}
            LIMIT 1
            """)
    ProcessManaged selectByHostIdAccountIdAndPath(@Param("hostId") String hostId,
                                                  @Param("accountId") String accountId,
                                                  @Param("deployPath") String deployPath);

    /**
     * 按 host_id 列表批量查 (宽容批量查, 静默忽略已删 ID, 不抛异常).
     * <p>
     * 区别于 {@code getById} (严格语义, 不存在抛异常). 用于级联删除时列出 host 下所有纳管记录.
     */
    @Select("SELECT * FROM process_managed WHERE host_id IN (#{hostIdsCsv})")
    List<ProcessManaged> selectByHostIdsCsv(@Param("hostIdsCsv") String hostIdsCsv);

    /**
     * 按 account_id 列表批量查 (宽容批量查, 静默忽略已删 ID, 不抛异常).
     * <p>
     * 用于级联删除时列出 account 下所有纳管记录.
     */
    @Select("SELECT * FROM process_managed WHERE account_id IN (#{accountIdsCsv})")
    List<ProcessManaged> selectByAccountIdsCsv(@Param("accountIdsCsv") String accountIdsCsv);

    // ============== 服务引用账号 (SPEC_SERVICE_REFERENCED_ACCOUNTS) ==============

    /**
     * 被服务引用的账号 id 全集 (去重, 排除 NULL).
     * <p>
     * 供「服务引用账号」页与动态目标模式 {@code SERVICE_REFERENCED} 解析目标用 — 每次触发实时重算,
     * 不缓存。返回值只含 id: 取不到的孤儿 id 由调用方 {@code listByIds} 静默忽略 (宽容语义)。
     */
    @Select("SELECT DISTINCT account_id FROM process_managed WHERE account_id IS NOT NULL")
    List<String> selectReferencedAccountIds();

    /**
     * 按 account_id 列表批量查纳管服务 (防 N+1, 仅用 #{}, 无字符串拼接).
     * <p>
     * 与 {@link #selectByAccountIdsCsv} 不同: 后者把整串当单个绑定值, 多 id 时 IN 语义不成立;
     * 本方法走 MyBatis {@code <foreach>} 逐个 #{id} 绑定, 空集合由调用方短路 (禁空 IN).
     */
    @Select("""
            <script>
            SELECT * FROM process_managed WHERE account_id IN
            <foreach collection="accountIds" item="aid" open="(" separator="," close=")">
              #{aid}
            </foreach>
            </script>
            """)
    List<ProcessManaged> selectByAccountIds(@Param("accountIds") List<String> accountIds);

    /**
     * 孤儿引用: 账号已删除、服务仍挂着的纳管记录.
     * <p>
     * 判定: {@code account_id IS NOT NULL AND account_id NOT IN (SELECT id FROM host_account)}。
     * 由 Service 层批量 fail-soft 补齐 username (= null, 账号已删) / hostIp 后装入 orphanServices,
     * 前端页头 alert 展示「N 个服务引用了已删除的账号」(见 SPEC §3.5)。
     */
    @Select("""
            SELECT p.* FROM process_managed p
            WHERE p.account_id IS NOT NULL
              AND p.account_id NOT IN (SELECT id FROM host_account)
            """)
    List<ProcessManaged> selectOrphanReferencedServices();

    /**
     * 按 hostId + 业务态统计 (首页 dashboard 计数, 后续 v2 探活触发判定也会复用).
     * <p>
     * 返回按 {@link ProcessBusinessState} 分组计数 (Map: state -> count).
     */
    @Select("SELECT business_state, COUNT(*) FROM process_managed WHERE host_id = #{hostId} GROUP BY business_state")
    List<Map<ProcessBusinessState, Long>> countByHostIdGroupByState(@Param("hostId") String hostId);

    // ============== 工作台聚合 ==============

    /** 工作台: 全局按业务态分组计数 (business_state 为 name 字符串) */
    @Select("SELECT business_state AS k, COUNT(*) AS c FROM process_managed GROUP BY business_state")
    List<KeyCount> countGroupByState();

    /** 工作台: 按主机 IP 聚合纳管数 Top N (JOIN host 拿 IP 展示) */
    @Select("""
            SELECT h.ip AS k, COUNT(*) AS c
            FROM process_managed p JOIN host h ON p.host_id = h.id
            GROUP BY h.ip
            ORDER BY c DESC
            LIMIT #{limit}
            """)
    List<KeyCount> countTopByHostIp(@Param("limit") int limit);

    /** 工作台: 最近变更原因 Top N (last_change_code 分布, NULL 排除) */
    @Select("""
            SELECT last_change_code AS k, COUNT(*) AS c
            FROM process_managed
            WHERE last_change_code IS NOT NULL
            GROUP BY last_change_code
            ORDER BY c DESC
            LIMIT #{limit}
            """)
    List<KeyCount> countTopChangeCodes(@Param("limit") int limit);

    /** 通用 (key, count) 投影 */
    record KeyCount(String k, long c) {
    }
}