package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建进程纳管 Request.
 * <p>
 * 字段白名单 (与 {@code IProcessManagedService.create} 对齐):
 * <ul>
 *     <li>{@code hostId} / {@code accountId} — 必填, Service 层校验归属</li>
 *     <li>{@code name} — 必填, 同 host 同账号下唯一 (V26 收窄)</li>
 *     <li>{@code entryMode} — 必填, {@link ProcessEntryMode#RUNNING} / {@link ProcessEntryMode#PENDING}</li>
 *     <li>{@code deployPath} — 必填, 不允许空格 / shell 元字符 (Service 校验)</li>
 *     <li>{@code execStart} — {@code entryMode=PENDING} 时必填; {@code RUNNING} 时可空</li>
 *     <li>{@code execStop} — 可空 (框架默认 SIGTERM → SIGKILL)</li>
 *     <li>{@code matchPatterns} — 可空 (v2.3: 允许先建无特征草稿, 到详情页「特征匹配」迭代;
 *     非空时每个元素必须是空白外的非空串; 启动 / 绑定进程前仍需至少 1 个包含特征)</li>
 *     <li>{@code excludePatterns} / {@code cwdPattern} — 可空 (v2 排除特征 / 工作目录特征,
 *     创建期可不填, 详情页特征向导迭代补充)</li>
 * </ul>
 * 不接受业务态字段 (businessState / mainPid / processUser / processCwd / processStartTime /
 * pinnedCmdline / lastMatchCount / lastChangeCode / lastChangeMessage / lastRestartAt /
 * lastRestartCount) — 一律由 Service 默认填充或后续启停链路写入.
 *
 * @author Yanglf
 */
public record ProcessManagedCreateRequest(
        @NotBlank @Size(max = 20) String hostId,
        @NotBlank @Size(max = 20) String accountId,
        @NotBlank @Size(max = 128) String name,
        @NotNull ProcessEntryMode entryMode,
        @NotBlank @Size(max = 512) String deployPath,
        @Size(max = 65535) String execStart,
        @Size(max = 65535) String execStop,
        List<@NotBlank @Size(max = 512) String> matchPatterns,
        List<@NotBlank @Size(max = 512) String> excludePatterns,
        @Size(max = 512) String cwdPattern
) {}