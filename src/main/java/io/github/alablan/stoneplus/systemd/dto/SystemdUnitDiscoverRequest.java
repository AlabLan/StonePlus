package io.github.alablan.stoneplus.systemd.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 远端 unit 枚举 Request (纳管创建页"选 unit"步骤).
 * <p>
 * 只需 主机 + 账号 — 与纳管记录无关, 是纳管<strong>之前</strong>的查询动作.
 * 账号类型不限: {@code systemctl list-units} 无特权要求, NORMAL 账号也能列.
 *
 * @author Yanglf
 */
public record SystemdUnitDiscoverRequest(
        @NotBlank @Size(max = 20) String hostId,
        @NotBlank @Size(max = 20) String accountId
) {}
