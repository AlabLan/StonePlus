package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;

import java.time.Instant;

/**
 * 密码变更日志出参 (任务详情 / 账号改密历史).
 * <p>
 * <strong>刻意不含两个密文列</strong> ({@code old_password_cipher} / {@code new_password_cipher}):
 * 它们是可离线爆破的密码等价物, 任何 API 都不返回. Mapper 的 select 投影已在查询侧排除,
 * 本 record 是第二道闸 —— 即便有人给投影加回了列, 也不会顺着 VO 漏出去.
 *
 * @param id                记录 ID (= change_password_log.id; 命令详情接口的入参)
 * @param source            来源: HOST_SSH 主机侧改密 / PLATFORM_STORED 库内存储密码编辑
 * @param createTime        发生时刻 (UTC)
 * @param accountId         目标账号 ID
 * @param ip                目标主机 IP
 * @param port              SSH 端口
 * @param username          目标账号用户名
 * @param operator          发起人
 * @param executorAccountId 实际执行账号 ID (仅 HOST_SSH; 凭据降级后为准)
 * @param executorType      实际执行账号类型 (仅 HOST_SSH)
 * @param strategy          CHPASSWD / MANUAL_EDIT
 * @param result            SUCCESS / FAILED
 * @param category          失败分类 (成功为 null)
 * @param verified          是否有 shadow 指纹级证据 (弱证据成功为 false)
 * @param ciphertextSynced  平台密文是否已同步为新密码
 * @param message           失败信息 (已脱敏)
 * @param beforeExpireTime  改密前过期时间
 * @param beforeNeverExpire 改密前是否永不过期
 * @param afterExpireTime   改密后过期时间 (chage -l 回查值; 回查失败 / 库内编辑为 null)
 * @param afterNeverExpire  改密后是否永不过期
 * @param commandLog        命令记录 JSON (仅详情接口返回; 列表查询为 null —— 命令串固定无密码,
 *                          指纹已远端脱敏; stdin 不记录所以无密码)
 * @author Yanglf
 */
public record ChangePasswordLogVO(
        String id,
        String source,
        Instant createTime,
        String accountId,
        String ip,
        Integer port,
        String username,
        String operator,
        String executorAccountId,
        String executorType,
        String strategy,
        String result,
        String category,
        Boolean verified,
        Boolean ciphertextSynced,
        String message,
        Instant beforeExpireTime,
        Boolean beforeNeverExpire,
        Instant afterExpireTime,
        Boolean afterNeverExpire,
        String commandLog
) {

    /** 实体 → VO. 枚举取 {@code name()} 字符串 (与 HTTP 出入参的其它枚举一致, 前端好映射). */
    public static ChangePasswordLogVO from(ChangePasswordLog log) {
        if (log == null) return null;
        return new ChangePasswordLogVO(
                log.getId(),
                log.getSource() != null ? log.getSource().name() : null,
                log.getCreateTime(),
                log.getAccountId(),
                log.getIp(),
                log.getPort(),
                log.getUsername(),
                log.getOperator(),
                log.getExecutorAccountId(),
                log.getExecutorType(),
                log.getStrategy(),
                log.getResult() != null ? log.getResult().name() : null,
                log.getCategory() != null ? log.getCategory().name() : null,
                log.getVerified(),
                log.getCiphertextSynced(),
                log.getMessage(),
                log.getBeforeExpireTime(),
                log.getBeforeNeverExpire(),
                log.getAfterExpireTime(),
                log.getAfterNeverExpire(),
                log.getCommandLog()
        );
    }
}
