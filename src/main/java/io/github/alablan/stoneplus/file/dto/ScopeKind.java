package io.github.alablan.stoneplus.file.dto;

/**
 * 文件管理入口类型 (SPEC_FILE_MANAGEMENT §0.3 / §2.1).
 *
 * @author Yanglf
 */
public enum ScopeKind {

    /** 主机入口 — root = 账号 home, 可越界上溯到 / */
    HOST,

    /** 通用服务入口 — root = process_managed.deploy_path, 锁死不可越界 */
    PROCESS_DEPLOY
}
