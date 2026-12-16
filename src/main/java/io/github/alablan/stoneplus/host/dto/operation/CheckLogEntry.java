package io.github.alablan.stoneplus.host.dto.operation;

/**
 * check_log 写入参数.
 * <p>
 * 字段语义:
 * <ul>
 *   <li>{@code accountId} - 目标账号 ID (逻辑外键 -> host_account.id)</li>
 *   <li>{@code success} - true=成功, false=失败</li>
 *   <li>{@code message} - 错误信息或附加说明 (可空)</li>
 *   <li>{@code category} - 失败分类, 见 {@link io.github.alablan.stoneplus.ssh.core.FailureCategory};
 *       成功时填 null (DB 列存 NULL); 失败时必填, 缺失按 UNKNOWN 兜底</li>
 *   <li>{@code password} - 检测时使用的密码 (AES 加密形态, 与 host_account.password 同 key);
 *       用于审计: 密码轮换后可追溯历史检测所用的密码; 可空</li>
 * </ul>
 *
 * @author Yanglf
 */
public record CheckLogEntry(
        String accountId,
        boolean success,
        String message,
        String category,
        String password
) {
    public CheckLogEntry {
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId must not be blank");
        }
    }
}
