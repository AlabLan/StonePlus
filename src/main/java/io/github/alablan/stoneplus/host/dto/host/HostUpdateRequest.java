package io.github.alablan.stoneplus.host.dto.host;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 更新主机 Request.
 * <p>
 * 字段白名单: 允许 {@code description} 和 {@code sshPort} (均为可选).
 * 任何 {@code null} 字段不会被写入 (MyBatis-Plus {@code FieldStrategy.NOT_NULL} 兜底),
 * 等价于"该字段不动".
 * <p>
 * 拒绝改动的字段:
 * <ul>
 *     <li>{@code ip} 是自然键, 不可改 - 改 ip 走"删除后新建"流程</li>
 *     <li>{@code osType/hostname/资产基础 10 项/资产身份 3 项} 由 SSH 采集回填, 任何手动改动都会被下次采集覆盖</li>
 *     <li>{@code status} 状态机由系统管理 (UNVERIFIED → VERIFIED → DISABLED/FAILED), 不接受外部指定</li>
 *     <li>{@code createdSource} 创建时一次性写入, 不可改</li>
 * </ul>
 * 标签通过 query param {@code labelIds} 传递, 与本 DTO 解耦.
 *
 * @author Yanglf
 */
public record HostUpdateRequest(
        @Min(1) @Max(65535) Integer sshPort,
        @Size(max = 255) String description
) {}
