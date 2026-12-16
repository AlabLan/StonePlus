package io.github.alablan.stoneplus.systemd.dto;

/**
 * 远端主机上的一条 systemd unit (unit 发现端点返回项, 供前端筛选/单选).
 * <p>
 * 由 {@code systemctl list-units --all} (运行状态) 与 {@code systemctl list-unit-files}
 * (开机自启状态) 两次查询合并而来 — 单靠前者会漏掉"已安装但从未加载"的 unit
 * (典型: 刚装的 disabled 服务), 单靠后者拿不到运行状态.
 *
 * <h2>字段可能为 null 的语义</h2>
 * <ul>
 *     <li>{@code activeState} / {@code subState} / {@code description} 为 null —
 *         该 unit 在 list-unit-files 里存在但<strong>未被 systemd 加载</strong>
 *         (从未启动过), 没有运行状态可言. 前端应显示为"未加载"而非"已停止"</li>
 *     <li>{@code unitFileState} 为 null — 该 unit 只在 list-units 里出现
 *         (瞬态 unit 等), 没有对应的 unit 文件</li>
 * </ul>
 *
 * @param unitName      unit 名 (纳管时的唯一标识)
 * @param loadState     LoadState 原值 (loaded / not-found / masked / error)
 * @param activeState   ActiveState 原值 (active / inactive / failed / activating ...)
 * @param subState      SubState 原值 (running / dead / failed ...)
 * @param unitFileState UnitFileState 原值 (enabled / disabled / masked / static)
 * @param description   systemctl show 的 Description
 * @author Yanglf
 */
public record SystemdUnitEntry(
        String unitName,
        String loadState,
        String activeState,
        String subState,
        String unitFileState,
        String description
) {}
