package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 检查/校验结果 (统一表示 checkSsh / getExpireTime / changePassword 的成功/失败).
 * <p>
 * DB 列 {@code host_account.last_check_result} 仍可为 NULL, NULL 表示"从未校验过"
 * (业务态 {@link #UNCHECKED}). SUCCESS / FAILED 写库时通过 MyBatis-Plus {@code @EnumValue}
 * 映射为字符串, NULL 不走枚举路径.
 * <p>
 * HTTP 出入参通过 Jackson {@code @JsonValue} 统一为语义化字符串, 前端可"复制粘贴回填"
 * (e.g. {@code "UNCHECKED"} 作为 query 参数回传).
 *
 * <h2>为什么 UNCHECKED 必须独立成态</h2>
 * "UNCHECKED" 不能在 SQL 层用 IS NULL 表示, 因为 page 接口要接收前端 query 参数
 * {@code ?lastCheckResult=UNCHECKED} 过滤"未校验"账号 — 之前 Service 层用
 * {@code if ("UNCHECKED".equals(s)) wrapper.isNull(...)} 兜底, 绕过了
 * {@link CheckResult} 的类型检查, 任何拼写错误到运行时才炸.
 *
 * @author Yanglf
 */
public enum CheckResult {

    /** 从未校验过 (DB 列 NULL 的业务态表示, 仅过滤路径使用, 写入路径不会写这个值) */
    UNCHECKED,
    /** 校验成功 */
    SUCCESS,
    /** 校验失败 */
    FAILED;

    @EnumValue
    @JsonValue
    private final String code;

    CheckResult() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}