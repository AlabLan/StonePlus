package io.github.alablan.stoneplus.file.audit;

/**
 * 文件操作类型 (SPEC_FILE_MANAGEMENT §9.2).
 *
 * @author Yanglf
 */
public enum FileOperation {

    LIST,
    /** 浏览器原生下载 (票据换出即记) */
    DOWNLOAD,
    /** 上传 (一个文件 = 一次请求 = 一条记录, 无论成败) */
    UPLOAD,
    /**
     * 上传前同名预检 (只提交文件名, 不传内容; SPEC §4.3.7).
     * <p>
     * 单独成值而非复用 {@link #LIST}: 触发意图不同 (用户主动浏览目录 vs 系统探测目标名是否占用),
     * 审计链上要能区分"谁在探测远端有哪些文件". 能力上弱于 LIST, 但同属"读取远端目录状态".
     */
    PRECHECK,
    /** 在线预览 / 打开编辑 / 删除预览清单 (内容或结构读取 — 与下载同为内容外泄敏感动作) */
    PREVIEW,
    /**
     * 大日志末尾快照 (GET /files/tail, PROPOSAL_FILE_TAIL §9) — 与 {@link #PREVIEW}
     * 同为内容读取, 不复用它: 触发意图不同 (整文件预览 vs 只看末尾),
     * 二期跟随轮询若上线, 按操作值区分审计口径才有落点.
     */
    TAIL,
    EDIT_SAVE,
    MKDIR,
    RENAME,
    /**
     * 复制 (文件或目录, 含递归目录树) — 与 {@link #MOVE} 分开记值.
     * <p>
     * 不复用 RENAME: 两者风险面不同 —— 重命名只改同一目录下的名字, 复制会在<b>另一个位置</b>
     * 造出一份新数据 (可能覆盖别人正在用的文件), 审计链上必须能区分.
     */
    COPY,
    /** 移动 (文件或目录) — 源路径会后消失, 是唯一会"同时改变两处"的写操作 */
    MOVE,
    CHMOD,
    DELETE
}
