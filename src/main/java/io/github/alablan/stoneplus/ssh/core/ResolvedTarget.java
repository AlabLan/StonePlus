package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * 已解析目标 - (HostIdentity, 业务标识) 二元组.
 * <p>
 * Pipeline 的执行单元: 一个 ResolvedTarget 对应一条 SSH future 一条连接一个 outcome.
 * 携带业务标识 (targetId) 让 {@link SshOperation#createTask(ResolvedTarget, SshOperationConfig)}
 * 能从 "同一 HostIdentity 下多业务对象" 中区分本次该操作哪个业务记录 ——
 * 解决 systemd / process 纳管场景同主机多纳管 identity 重复的问题.
 * <p>
 * 与 {@link HostIdentity} 的关系: HostIdentity 只覆盖 (ip, user, port) 三元组,
 * 同主机同账号纳管 N 个 unit / N 个进程时 identity 全部相同;
 * ResolvedTarget 在其基础上加 targetId 维度, 让每个业务对象都拿到独立的执行单元.
 * <p>
 * 默认 (targetId=null) 兼容旧路径: {@link TargetResolver#resolve} 经
 * {@link TargetResolver#resolveTargets} 默认实现包装后 targetId=null,
 * 现有 op 的 createTask(HostIdentity, C) 旧签名不受影响.
 *
 * @param identity SSH 连接标识 (ip/user/port)
 * @param targetId 业务标识透传 (e.g. serviceId / processId / accountId); null 表示旧路径兼容
 * @author Yanglf
 */
public record ResolvedTarget(HostIdentity identity, String targetId) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public ResolvedTarget {
        Objects.requireNonNull(identity, "identity must not be null");
        // targetId 允许 null (旧路径兼容: resolve() 默认包装产生 null targetId)
    }

    /** 兼容旧路径的便捷构造: identity 已知, targetId 留待 createTask 自行从 config 取. */
    public ResolvedTarget(HostIdentity identity) {
        this(identity, null);
    }
}
