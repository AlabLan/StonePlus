package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.ssh.shell.ShellSession;
import lombok.Getter;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 受管会话 — {@link ShellSession} + 审计元数据.
 * <p>
 * {@code ShellSession} 只懂 SSH (身份、状态、字节流), 不懂业务;
 * 本类补齐审计与限额需要的业务维度 (谁、连了哪台、何时最后活跃、执行了几条命令).
 * 两者 1:1 绑定, 由 {@link ShellSessionManager} 统一登记.
 *
 * <h2>时间口径</h2>
 * <p>全部用 epoch millis: 计算空闲/存活时不需要时区; 落库时由审计层用
 * {@code Instant.ofEpochMilli()} 转成 UTC datetime, 与项目"UTC 存储"约定一致.
 *
 * @author Yanglf
 */
@Getter
public class ManagedSession {

    private final String sessionId;
    private final ShellSession shell;
    private final CurrentUser user;

    // ===== 目标快照 (来自 OpenRequest) =====
    private final String hostId;
    private final String hostIp;
    private final int sshPort;
    private final String hostAccountId;
    private final String sshUsername;
    private final String clientIp;

    /** 会话创建时刻 (epoch millis) */
    private final long startedAtMillis;
    /** 最后一次活动时刻 — 入站 (用户输入) 与出站 (终端输出) 都会 touch */
    private volatile long lastActivityMillis;
    /** 累计命令条数 — Manager.fireCommand 里递增, onClosed 时快照给审计 */
    private final AtomicLong commandCount = new AtomicLong();

    public ManagedSession(String sessionId, ShellSession shell, OpenRequest request) {
        this.sessionId = sessionId;
        this.shell = shell;
        this.user = request.user();
        this.hostId = request.hostId();
        this.hostIp = request.hostIp();
        this.sshPort = request.sshPort();
        this.hostAccountId = request.hostAccountId();
        this.sshUsername = request.sshUsername();
        this.clientIp = request.clientIp();
        this.startedAtMillis = System.currentTimeMillis();
        this.lastActivityMillis = this.startedAtMillis;
    }

    /** 活动心跳 — Handler 在收发数据时调用, reaper 据此判定空闲 */
    public void touch() {
        lastActivityMillis = System.currentTimeMillis();
    }

    /** 空闲时长 (毫秒) */
    public long idleMillis() {
        return System.currentTimeMillis() - lastActivityMillis;
    }

    /** 存活时长 (毫秒) */
    public long ageMillis() {
        return System.currentTimeMillis() - startedAtMillis;
    }

    /** 命令计数 +1, 返回新值 */
    public long incrementCommandCount() {
        return commandCount.incrementAndGet();
    }
}
