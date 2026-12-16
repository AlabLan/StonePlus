package io.github.alablan.stoneplus.systemd.dto;

import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建 systemd 服务纳管 Request.
 * <p>
 * 字段白名单 (与 {@code ISystemdService.create} 对齐):
 * <ul>
 *     <li>{@code hostId} / {@code accountId} — 必填, Service 层校验归属</li>
 *     <li>{@code unitName} — 必填, 字符集 {@code [A-Za-z0-9@:_.-]} + 不以 -/. 开头 + ≤255,
 *     同 host 下唯一</li>
 *     <li>{@code entryMode} — 可空, 见 {@link SystemdEntryMode}; 不传兜底 TO_INSTALL</li>
 *     <li>{@code labelIds} — 可空 (共用 {@code process_label} 标签定义)</li>
 * </ul>
 * 不接受业务态字段 (serviceState / 快照字段 / lastChange* / lastSyncAt) —
 * 一律由 Service 默认填充 (UNKNOWN) 或探测/操作链路写入.
 *
 * <h2>两个入口都不校验 unit 在远端是否存在</h2>
 * <ul>
 *     <li>{@link SystemdEntryMode#EXISTING} — unit 名来自"远端 unit 列表"选择结果,
 *         创建成功后由调用方立即触发一次探活落真实态</li>
 *     <li>{@link SystemdEntryMode#TO_INSTALL} — 用户手填 unit 名, 纳管即 UNKNOWN,
 *         仅可探活; 装好服务后探活转真实态</li>
 * </ul>
 *
 * @author Yanglf
 */
public record SystemdServiceCreateRequest(
        @NotBlank @Size(max = 20) String hostId,
        @NotBlank @Size(max = 20) String accountId,
        @NotBlank @Size(max = 255) String unitName,
        SystemdEntryMode entryMode,
        List<String> labelIds
) {}
