package io.github.alablan.stoneplus.ssh.core;

import java.io.Closeable;

/**
 * SSH 命令执行连接抽象接口.
 * <p>
 * 设计模式: Adapter - 屏蔽 JSch / Apache MINA SSHD 底层差异.
 * 所有 SSH Operation 一律面向此接口编程, 不直接依赖具体实现.
 * <p>
 * 当前实现类: {@code JschSshConnection} (JSch).
 * <p>
 * 历史说明 (2026-09-24): 本接口曾含 SFTP (upload/download/listDir/mkdir/remove/rename/
 * chmod/exists/md5 共 9 个) 与端口转发 (localForward/remoteForward/dynamicForward 共 3 个)
 * 合计 12 个方法, 全仓 main 业务代码零调用 — 文件管理走独立的
 * {@code file/transport/RemoteFileTransport} (MINA SFTP 富客户端, 与本接口平级不继承),
 * 高权限操作走 {@code file/elevated/SudoSession} (MINA exec 通道 + sudo -S 提权).
 * 死方法已从契约移除; 需要文件传输的组件应使用 file 包传输层, 而非本接口.
 *
 * @author Yanglf
 */
public interface SshConnection extends Closeable {

    /** 获取连接对应的主机账号 */
    HostIdentity identity();

    /** 测试连接是否可用 */
    boolean isConnected();

    // ============== 命令执行 ==============

    /**
     * 执行单条命令.
     *
     * @param command      要执行的 shell 命令
     * @param input        stdin 输入 (如密码)
     * @param timeoutMs    超时时间 (毫秒)
     * @return 命令执行结果
     */
    CommandResult exec(String command, String input, long timeoutMs);

    /** 执行命令 (无 stdin 输入) */
    default CommandResult exec(String command, long timeoutMs) {
        return exec(command, null, timeoutMs);
    }

    // ============== 关闭 ==============

    @Override
    void close();

    // ============== 内部值对象 ==============

    /**
     * 命令执行结果.
     */
    record CommandResult(int exitCode, String stdout, String stderr, long elapsedMs) {
        public boolean isSuccess() {
            return exitCode == 0;
        }
        public boolean failed() {
            return !isSuccess();
        }
    }
}
