package io.github.alablan.stoneplus.process.dto;

/**
 * 部署目录检测结果 (2026-09-10, 表单辅助能力).
 * <p>
 * 五态 — <strong>所有结果都只是提示, 不拦截保存</strong>:
 * <ul>
 *     <li>{@link Status#EXISTS} — 目录存在且当前账号可访问 (stat 成功)</li>
 *     <li>{@link Status#NOT_FOUND} — 远端确认不存在 (SFTP SSH_FX_NO_SUCH_FILE)</li>
 *     <li>{@link Status#NO_ACCESS} — 目录存在但当前账号无权访问 (SSH_FX_PERMISSION_DENIED;
 *     "存在"是客观事实, 不算不存在)</li>
 *     <li>{@link Status#INVALID} — 本地表单/归属问题 (非绝对路径 / 主机禁用 / 账号不归属)</li>
 *     <li>{@link Status#UNREACHABLE} — 未能校验 (连接/认证失败等), 附原因</li>
 * </ul>
 *
 * @author Yanglf
 */
public record DeployPathCheckResult(Status status, String message) {

    public enum Status {
        EXISTS,
        NOT_FOUND,
        NO_ACCESS,
        INVALID,
        UNREACHABLE
    }
}
