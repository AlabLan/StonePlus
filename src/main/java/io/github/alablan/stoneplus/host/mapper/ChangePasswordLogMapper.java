package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

/**
 * change_password_log 表 Mapper.
 * <p>
 * <strong>投影是安全边界, 不是性能优化</strong>: 两个密文列 ({@code old_password_cipher} /
 * {@code new_password_cipher}) 在<b>任何</b>查询里都必须被排除 —— 它们可离线爆破, 等价于密码本体.
 * 因此本 Mapper 一律显式列出列名 (而不是 {@code SELECT *}), 让"漏一列"变成编译期可见的差异,
 * 而不是靠每个调用方自觉. 写操作复用 BaseMapper.insert.
 * <p>
 * 列表查询额外排除 {@code command_log} (大 JSON, 列表页只回摘要), 与 process / systemd
 * 的 op-items 端点同一口径; 命令原文走 {@link #selectDetailById} (taskId + itemId 二次校验).
 *
 * @author Yanglf
 */
@Mapper
public interface ChangePasswordLogMapper extends BaseMapper<ChangePasswordLog> {

    /** 列表投影 (排除两个密文列 + command_log) */
    String LIST_COLUMNS = """
            id, source, task_id, account_id, ip, port, username, operator,
            executor_account_id, executor_type, strategy, result, category,
            verified, ciphertext_synced, message,
            before_expire_time, before_never_expire, after_expire_time, after_never_expire,
            create_time
            """;

    /**
     * 按 task_id 分页 (任务详情用).
     * <p>
     * 命中 {@code idx_task}. 只有 HOST_SSH 行有 task_id, 因此本查询天然不返回库内编辑行.
     */
    @Select("SELECT " + LIST_COLUMNS + " FROM change_password_log "
            + "WHERE task_id = #{taskId} ORDER BY create_time DESC")
    IPage<ChangePasswordLog> selectPageByTask(IPage<ChangePasswordLog> page,
                                              @Param("taskId") String taskId);

    /**
     * 按 account_id 分页 (账号详情·改密历史用).
     * <p>
     * 命中 {@code idx_account_time (account_id, create_time DESC)} —— V18 已建, 无需新索引.
     * <b>两个来源都返回</b>: 用户问"这个账号的密码什么时候被谁改过", 答案既包括主机侧改密,
     * 也包括"只改了平台密文"那次 —— 后者恰恰是排查"平台和主机对不上"的关键线索.
     * dateFrom / dateTo 半开区间过滤 create_time (null = 不限制, 对齐 login-logs 口径).
     */
    /**
     * 按账号分页 SQL — 与 {@link #selectPageByTask} 共用 {@link #LIST_COLUMNS} 投影 (单源).
     * {@code <script>} 包裹以支持时间区间可选条件; LIST_COLUMNS 文本块自带尾换行,
     * 因此后续子句各自独立成行.
     */
    String PAGE_BY_ACCOUNT_SQL = "<script>\n"
            + "SELECT " + LIST_COLUMNS
            + "FROM change_password_log\n"
            + "WHERE account_id = #{accountId}\n"
            + "<if test='dateFrom != null'>AND create_time &gt;= #{dateFrom}</if>\n"
            + "<if test='dateTo != null'>AND create_time &lt;= #{dateTo}</if>\n"
            + "ORDER BY create_time DESC\n"
            + "</script>";

    @Select(PAGE_BY_ACCOUNT_SQL)
    IPage<ChangePasswordLog> selectPageByAccount(IPage<ChangePasswordLog> page,
                                                 @Param("accountId") String accountId,
                                                 @Param("dateFrom") Instant dateFrom,
                                                 @Param("dateTo") Instant dateTo);

    /**
     * 单条详情 (含 command_log, 仍排除两个密文列).
     * <p>
     * 取不到 (id 不存在) 返回 null, 由 Controller 转 TASK_ITEM_NOT_FOUND.
     */
    @Select("SELECT " + LIST_COLUMNS + ", command_log FROM change_password_log WHERE id = #{id}")
    ChangePasswordLog selectDetailById(@Param("id") String id);
}
