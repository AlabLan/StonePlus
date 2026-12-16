package io.github.alablan.stoneplus.file.audit;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 文件管理操作审计 Mapper — BaseMapper insert 即可, 无自定义 SQL.
 *
 * @author Yanglf
 */
@Mapper
public interface FileOperationLogMapper extends BaseMapper<FileOperationLog> {

    /**
     * 统计 5 分钟窗口内同一 host+account+path 成功 EDIT_SAVE 次数 (SPEC §11.1.1).
     * <p>
     * 用于"本次保存前是否有过冲突保存"判断 — N = 0 表示无冲突, N > 0 表示
     * 前 5 分钟有 N 次成功保存, 写入审计时该条 conflict_count = N.
     * <p>
     * 索引: 5 分钟内同 host+account+path 命中极罕见, 不加新索引走全表扫;
     * 量大后再评估 (v2, 走 idx_host_time + 范围过滤 + path 内存匹配).
     */
    @Select("SELECT COUNT(*) FROM file_operation_log "
            + "WHERE host_id = #{hostId} "
            + "  AND account_id = #{accountId} "
            + "  AND path = #{path} "
            + "  AND operation = 'EDIT_SAVE' "
            + "  AND success = 1 "
            + "  AND create_time >= DATE_SUB(UTC_TIMESTAMP(), INTERVAL #{windowMinutes} MINUTE)")
    int countRecentEdits(@Param("hostId") String hostId,
                         @Param("accountId") String accountId,
                         @Param("path") String path,
                         @Param("windowMinutes") int windowMinutes);
}
