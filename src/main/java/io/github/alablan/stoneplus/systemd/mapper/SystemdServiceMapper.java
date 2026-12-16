package io.github.alablan.stoneplus.systemd.mapper;

import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * {@link SystemdService} Mapper.
 * <p>
 * BaseMapper CRUD + 唯一性校验自定义方法 (与 {@code ProcessManagedMapper} 同模式)
 * + 工作台聚合查询.
 *
 * @author Yanglf
 */
@Mapper
public interface SystemdServiceMapper extends BaseMapper<SystemdService> {

    /**
     * 按 (host_id, unit_name) 查唯一性 (DB 唯一键 {@code uk_host_unit} 兜底前的快速路径).
     * <p>
     * 返回值:
     * <ul>
     *     <li>{@code null} — 不存在, 可建</li>
     *     <li>非 null — 同 host 下同 unit 已纳管</li>
     * </ul>
     */
    @Select("SELECT * FROM systemd_service WHERE host_id = #{hostId} AND unit_name = #{unitName} LIMIT 1")
    SystemdService selectByHostIdAndUnitName(@Param("hostId") String hostId,
                                             @Param("unitName") String unitName);

    // ============== 工作台聚合 ==============

    /** 工作台: 全局按业务态分组计数 (service_state 为 name 字符串) */
    @Select("SELECT service_state AS k, COUNT(*) AS c FROM systemd_service GROUP BY service_state")
    List<KeyCount> countGroupByState();

    /** 工作台: 按主机 IP 聚合纳管数 Top N (JOIN host 拿 IP 展示) */
    @Select("""
            SELECT h.ip AS k, COUNT(*) AS c
            FROM systemd_service s JOIN host h ON s.host_id = h.id
            GROUP BY h.ip
            ORDER BY c DESC
            LIMIT #{limit}
            """)
    List<KeyCount> countTopByHostIp(@Param("limit") int limit);

    /** 工作台: 最近变更原因 Top N (last_change_code 分布, NULL 排除) */
    @Select("""
            SELECT last_change_code AS k, COUNT(*) AS c
            FROM systemd_service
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
