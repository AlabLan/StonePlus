package io.github.alablan.stoneplus.ssh.core;

import java.util.List;

/**
 * Operation 目标主机解析器 - 业务侧 SPI.
 * <p>
 * Operation 本身只需声明 {@code targetResolver()}, 具体的"哪些 host 该被操作"
 * 由业务包实现 (e.g. {@code HostCollectionTargetResolver} 按
 * {@code IHostService.listAllNeedingCollection} 拉取), 让 {@code ssh.core}
 * 不持有 host / 账号相关的 import.
 * <p>
 * <b>双签名</b> (2026-09-08 SPI 扩展):
 * <ul>
 *     <li>{@link #resolve} - 原始签名, 返回 {@code List<HostIdentity>}; 适用于
 *         "identity 天然唯一" 的 op (账号类: 一个账号一个 identity). 兼容旧实现.</li>
 *     <li>{@link #resolveTargets} - 批量签名, 返回 {@code List<ResolvedTarget>};
 *         适用于 "同主机多业务对象" 的 op (systemd/process 纳管: 同 host+account
 *         下多个 unit / 多个进程). targetId 让 Pipeline 的 {@code createTask}
 *         能区分本次该操作哪个业务记录.</li>
 * </ul>
 * 默认实现双向桥接: resolveTargets 包装 resolve 结果 (targetId=null); resolve
 * 不再 override 的旧 op 自动经此桥接走批量路径.
 *
 * @param <C> SshOperationConfig 子类
 * @author Yanglf
 * @see SshOperation#targetResolver()
 */
public interface TargetResolver<C extends SshOperationConfig> {

    /**
     * 根据 config 解析出实际要操作的主机列表 (旧签名).
     * <p>
     * 实现: 查 DB / 取传入的 identities / 按标签筛选等.
     * <strong>不得</strong>在实现内修改 host.status 等业务字段 — 那是
     * {@code ResultHandler} 的职责.
     * <p>
     * 新 op 优先实现 {@link #resolveTargets}; 仅当 "identity 天然唯一"
     * (账号类场景) 时实现本方法即可, 默认桥接会自动适配批量路径.
     */
    List<HostIdentity> resolve(C config);

    /**
     * 根据 config 解析出已绑定业务标识的目标列表 (批量签名, 2026-09-08 SPI 扩展).
     * <p>
     * Pipeline 实际调用此方法. 默认实现把 {@link #resolve} 结果包装为
     * {@code ResolvedTarget(identity, null)} —— 旧 op 零改动自动兼容.
     * <p>
     * 需要 targetId 的 op (纳管场景: identity 重复) override 本方法, 为每个
     * 业务对象产出独立的 {@link ResolvedTarget} (同主机 N 个纳管 = N 个
     * targetId 不同但 identity 可能相同的 ResolvedTarget, Pipeline 不去重).
     * <p>
     * 宽容解析: 调度侧已过滤空集 → SKIPPED; Resolver 内对 "config 中已删的
     * 业务对象" 应跳过 (返回时 omit), 而非抛异常, 避免"一个删了整个批失败".
     */
    default List<ResolvedTarget> resolveTargets(C config) {
        List<HostIdentity> identities = resolve(config);
        if (identities == null || identities.isEmpty()) {
            return List.of();
        }
        var out = new java.util.ArrayList<ResolvedTarget>(identities.size());
        for (HostIdentity id : identities) {
            out.add(new ResolvedTarget(id, null));
        }
        return out;
    }
}