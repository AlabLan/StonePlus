package io.github.alablan.stoneplus.distribution.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.distribution.enums.FileDistErrorCategory;
import io.github.alablan.stoneplus.distribution.enums.FileDistExistPolicy;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import io.github.alablan.stoneplus.distribution.enums.FileDistStage;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 文件分发行记录表 (SPEC_FILE_DISTRIBUTION §3.2) — 一行 = 一个源到目标的分发.
 * <p>
 * 写入模型 (与 Pipeline 的 TaskItemWriter SPI 刻意不同): 导入时 INSERT (含校验结果),
 * 执行中由<b>行 runner 单线程</b>逐行 UPDATE (状态机推进 + 进度节流回写),
 * 行终态一次性写 command_log. 单写者模型 → 无乐观锁需求.
 * <p>
 * IP/用户名快照列冗余存储: 行详情与预检标注免联表, 主机删除后结果仍可读.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("file_dist_item")
public class FileDistItem extends CreateOnlyBaseEntity {

    @TableField("task_id")
    private String taskId;

    /** Excel 行号 (展示定位) */
    @TableField("row_num")
    private Integer rowNum;

    // ---- 源侧 (LOCAL 时 host/account 为空) ----

    @TableField("src_location")
    private FileDistSrcLocation srcLocation;

    @TableField("src_type")
    private FileDistSrcType srcType;

    @TableField("src_host_id")
    private String srcHostId;

    @TableField("src_account_id")
    private String srcAccountId;

    /** 源主机 IP 快照 */
    @TableField("src_ip")
    private String srcIp;

    /** 源账号快照 */
    @TableField("src_username")
    private String srcUsername;

    @TableField("src_path")
    private String srcPath;

    // ---- 目标侧 ----

    @TableField("dst_host_id")
    private String dstHostId;

    @TableField("dst_account_id")
    private String dstAccountId;

    /** 目标主机 IP 快照 */
    @TableField("dst_ip")
    private String dstIp;

    /** 目标账号快照 */
    @TableField("dst_username")
    private String dstUsername;

    @TableField("dst_path")
    private String dstPath;

    /** 目录解包后的名称 (NULL = 源目录同名); 文件模式恒 NULL */
    @TableField("dst_name")
    private String dstName;

    /** 目标父目录不存在时是否 mkdir -p */
    @TableField("mkdir_flag")
    private Boolean mkdirFlag;

    @TableField("exist_policy")
    private FileDistExistPolicy existPolicy;

    /** 目标侧传输前命令 (可空) */
    @TableField("pre_command")
    private String preCommand;

    /** 目标侧传输后命令 (可空) */
    @TableField("post_command")
    private String postCommand;

    // ---- 状态机 ----

    @TableField("status")
    private FileDistItemStatus status;

    /** 当前阶段 (RUNNING 时展示用) */
    @TableField("stage")
    private FileDistStage stage;

    /** 失败阶段 */
    @TableField("fail_stage")
    private FileDistStage failStage;

    @TableField("error_category")
    private FileDistErrorCategory errorCategory;

    /** 用户可读文案 (账号/路径/远端原因三要素) */
    @TableField("error_message")
    private String errorMessage;

    // ---- 校验与进度 ----

    /** 源侧 md5 (目录模式 = 打包产物 md5) */
    @TableField("src_md5")
    private String srcMd5;

    /** 目标侧 md5 (post 失败时证明文件已落位) */
    @TableField("dst_md5")
    private String dstMd5;

    /** 源侧大小 (目录 = 打包产物大小, 预检期为 du 估算) */
    @TableField("src_file_size")
    private Long srcFileSize;

    /** TRANSFER 阶段节流回写, 进度分子 */
    @TableField("bytes_transferred")
    private Long bytesTransferred;

    /** 预检发现目标同名文件/目录已存在 (展示用, 执行期以实时 stat 为准) */
    @TableField("dst_exists")
    private Boolean dstExists;

    /** 预检发现目标父目录是否存在 (三态展示第二维度: false+勾创建=父目录将创建 / false+未勾=行无效; NULL=未判定) */
    @TableField("dst_parent_exists")
    private Boolean dstParentExists;

    /** 实际备份路径 (BACKUP 阶段写入, 恢复线索 + 审计) */
    @TableField("backup_path")
    private String backupPath;

    /** 命令日志 JSON (行终态一次性写入, SPEC §4.1) */
    @TableField("command_log")
    private String commandLog;

    /** 行耗时 (毫秒) */
    @TableField("duration_ms")
    private Long durationMs;
}
