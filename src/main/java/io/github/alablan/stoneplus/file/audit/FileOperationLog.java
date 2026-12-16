package io.github.alablan.stoneplus.file.audit;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 文件管理操作审计实体 — insert-only (SPEC_FILE_MANAGEMENT §9.2).
 * <p>
 * 复用 {@code terminal_session_command} 的范式 (CreateOnlyBaseEntity, 无 update 列).
 * 用户 / 主机 / SSH 账号全部冗余快照 — 改名 / 删除后历史仍可还原现场.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("file_operation_log")
public class FileOperationLog extends CreateOnlyBaseEntity {

    @TableField("user_id")
    private String userId;

    @TableField("username")
    private String username;

    @TableField("host_id")
    private String hostId;

    @TableField("host_ip")
    private String hostIp;

    @TableField("account_id")
    private String accountId;

    @TableField("ssh_username")
    private String sshUsername;

    @TableField("scope")
    private String scope;

    @TableField("root_path")
    private String rootPath;

    /** 操作路径 (canonical 后, 列表为当前目录) */
    @TableField("path")
    private String path;

    @TableField("operation")
    private String operation;

    @TableField("success")
    private Boolean success;

    @TableField("error_code")
    private String errorCode;

    @TableField("error_message")
    private String errorMessage;

    /** 删除=条目数 / 上传下载=字节数; 其余 NULL */
    @TableField("affected_count")
    private Long affectedCount;

    /**
     * 本次保存前 5 分钟窗口内, 同一 host+account+path 成功 EDIT_SAVE 次数
     * (SPEC_FILE_MANAGEMENT §11.1.1 P0 事后追溯锚点).
     * <p>
     * 默认 0 = 无冲突; &gt; 0 = 前 5 分钟有 N 次别人 / 自己成功保存过同一文件.
     * 仅 EDIT_SAVE 路径计算, 其它操作固定 0.
     */
    @TableField("conflict_count")
    private Integer conflictCount;

    /**
     * 本次操作是否以 sudo / root 身份执行 (V17, V13.5 sudo 高权限通道).
     * <p>
     * 高权限操作的 ssh_username 仍是登录账号名 —— 不加这一列就答不出
     * "谁用 root 身份动过这个文件". 存量记录一律 0 (DDL 默认, 事实值而非未知).
     */
    @TableField("elevated")
    private Boolean elevated;
}
