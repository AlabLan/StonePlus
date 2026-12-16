package io.github.alablan.stoneplus.file.dto;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;

/**
 * 入口作用域 — 一个概念的两个配置 (SPEC_FILE_MANAGEMENT §0.3 / §2).
 * <p>
 * 抽象后 Controller / Service / PathGuard 全部只有一套实现, 避免"主机版"和"服务版"
 * 两份逻辑后期漂移 (项目里 process/ 与 systemd/ 已踩过两个平行包大量同构的形态).
 *
 * @param hostId         主机 id
 * @param accountId      SSH 账号 id
 * @param root           规范化后的绝对路径, 无尾部斜杠
 * @param allowEscape    主机入口=true (可上溯到 /); 服务入口=false (锁死)
 * @param kind           入口类型
 * @param homeUnresolved 主机入口下 home 目录解析失败, root 降级为 "/" (前端需提示)
 * @param identity       SSH 连接目标 (ip / user / port)
 * @param accountType    账号权限类型 (ROOT / SUDO_NOPASS / SUDO_PASS / NORMAL) —
 *                       高权限通道的唯一判据 (V13.5). 解析入口时顺手带出来,
 *                       避免每个端点再查一次 host_account
 * @author Yanglf
 */
public record FileScope(
        String hostId,
        String accountId,
        String root,
        boolean allowEscape,
        ScopeKind kind,
        boolean homeUnresolved,
        HostIdentity identity,
        AccountType accountType
) {

    /**
     * 兼容构造 (不含账号类型) — 仅供历史调用点与单测使用, 生产路径一律走
     * {@link FileScopeResolver}, 它必然带上 accountType.
     * <p>
     * accountType 为空时 {@link #sudoCapable()} 返回 false —— 保守判定, 宁可少给权限.
     */
    public FileScope(String hostId, String accountId, String root, boolean allowEscape,
                     ScopeKind kind, boolean homeUnresolved, HostIdentity identity) {
        this(hostId, accountId, root, allowEscape, kind, homeUnresolved, identity, null);
    }

    /**
     * 该账号是否具备提权能力 (V13.5 sudo 高权限通道的唯一判据).
     * <p>
     * 判定口径与 systemd 模块的 {@code SYSTEMD_ACCOUNT_NO_PRIVILEGE}(30_093) <b>完全一致</b>:
     * 只看 {@code host_account.account_type}, 不做运行时探测 —— 类型登记错了 / 权限被撤销
     * 时由真实 sudo 执行失败兜底报错, 不用探测为本就确定的结论再付一次远端往返.
     */
    public boolean sudoCapable() {
        return accountType != null && accountType != AccountType.NORMAL;
    }
}
