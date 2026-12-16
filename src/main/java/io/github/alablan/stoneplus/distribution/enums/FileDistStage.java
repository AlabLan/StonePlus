package io.github.alablan.stoneplus.distribution.enums;

/**
 * 行执行阶段 (SPEC_FILE_DISTRIBUTION §4).
 * <p>
 * 用途: {@code file_dist_item.stage} 在 RUNNING 期间展示"当前走到哪一步"
 * (前端进度条语义), {@code fail_stage} 记录失败时停在哪个阶段
 * (为二期"只补跑 post"的行级重试留落点).
 *
 * @author Yanglf
 */
public enum FileDistStage {
    /** 静态校验失败 (仅作为 fail_stage 值; 静态失败行不进入执行状态机) */
    PARSE,
    /** 预检失败 (仅作为 fail_stage 值; 预检失败行与静态失败同池 INVALID) */
    PRECHECK,
    /** 执行期复核: 主机/账号状态重查 (导入→执行之间可能被禁用) */
    RECHECK,
    /** 源目录打包 (仅 REMOTE+DIR; LOCAL+DIR 是流式 tar 无独立阶段) */
    PACK,
    /** 源 md5 + 大小 (目录模式=打包产物; 按源缓存) */
    SOURCE_MD5,
    /** 目标同名检查 (SKIP 策略命中 → 行 SKIPPED) */
    SKIP_CHECK,
    /** 目标父目录 mkdir -p (按需) */
    MKDIR,
    /** 目标侧传输前命令 */
    PRE_SHELL,
    /** 传输 (进度回写阶段) */
    TRANSFER,
    /** 目标侧 md5 校验 */
    VERIFY,
    /** 备份已存在的目标 (文件 cp -p / 目录 mv 改名) */
    BACKUP,
    /** 文件模式: 临时文件 mv 落位 */
    MOVE,
    /** 目录模式: 解包 → 按目标名称改名 → 清理临时 tar */
    UNPACK,
    /** 目标侧传输后命令 */
    POST_SHELL
}
