package io.github.alablan.stoneplus.systemd.service.internal;

/**
 * {@code systemctl show} 输出解析产物 — 单个 unit 的状态快照.
 * <p>
 * 字段全部为原始值 (不做枚举映射), 由消费方按需判定:
 * <ul>
 *     <li>{@code activeState} → {@code SystemdServiceState} 经
 *     {@link SystemdCommands#mapState(String)} 映射</li>
 *     <li>{@code loadState} / {@code unitFileState} 原值落库, 提交门禁消费
 *     (not-found / masked 拒变更操作)</li>
 *     <li>{@code mainPid} 解析时已把 {@code 0} 归一为 {@code null}</li>
 * </ul>
 *
 * @param loadState      LoadState (loaded / not-found / masked / error)
 * @param activeState    ActiveState (active / inactive / failed / activating ...)
 * @param subState       SubState (running / dead / failed / auto-restart ...)
 * @param unitFileState  UnitFileState (enabled / disabled / masked / static)
 * @param mainPid        MainPID (0 已归一为 null)
 * @param description    Description (可空)
 * @author Yanglf
 */
public record SystemdUnitSnapshot(
        String loadState,
        String activeState,
        String subState,
        String unitFileState,
        Integer mainPid,
        String description
) {
}
