package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 账号操作历史类型 (统一表 {@code host_account_check_log} 的 check_type 列).
 *
 * @author Yanglf
 */
public enum CheckType {

    /** checkSsh 操作 - 验证账号 SSH 登录 */
    LOGIN_CHECK,
    /** getExpireTime 操作 - 查询密码过期时间 */
    EXPIRE_QUERY,
    /** changePassword 操作 - 重置密码 */
    PASSWORD_RESET;

    @EnumValue
    @JsonValue
    private final String code;

    CheckType() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
