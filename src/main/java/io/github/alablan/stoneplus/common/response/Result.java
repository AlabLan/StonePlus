package io.github.alablan.stoneplus.common.response;

import java.io.Serial;
import java.io.Serializable;
import java.util.Optional;

/**
 * 统一 API 响应封装.
 * <p>
 * 不可变 record 类型, 线程安全, 序列化友好.
 * 所有 Controller 统一返回 {@code Result<T>}.
 *
 * @param <T> 业务数据类型
 * @author Yanglf
 */
public record Result<T>(int code, String message, T data, long timestamp) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public Result {
        timestamp = System.currentTimeMillis();
    }

    // ============== 静态工厂 ==============

    public static <T> Result<T> ok() {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), null, 0L);
    }

    public static <T> Result<T> ok(T data) {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data, 0L);
    }

    public static <T> Result<T> ok(String message, T data) {
        return new Result<>(ResultCode.SUCCESS.getCode(), message, data, 0L);
    }

    public static <T> Result<T> fail() {
        return new Result<>(ResultCode.FAIL.getCode(), ResultCode.FAIL.getMessage(), null, 0L);
    }

    public static <T> Result<T> fail(String message) {
        return new Result<>(ResultCode.FAIL.getCode(), message, null, 0L);
    }

    public static <T> Result<T> fail(ResultCode code) {
        return new Result<>(code.getCode(), code.getMessage(), null, 0L);
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null, 0L);
    }

    /**
     * 带 data 的失败响应 — 供 {@code GlobalExceptionHandler} 在业务异常需要
     * 携带额外上下文时使用 (如 SPEC §3.5: 403 时 data 携带当前角色).
     */
    public static <T> Result<T> fail(int code, String message, T data) {
        return new Result<>(code, message, data, 0L);
    }

    public static <T> Result<T> of(ResultCode code, T data) {
        return new Result<>(code.getCode(), code.getMessage(), data, 0L);
    }

    // ============== 便捷方法 ==============

    public boolean isSuccess() {
        return code == ResultCode.SUCCESS.getCode();
    }

    public boolean isFail() {
        return !isSuccess();
    }

    public Optional<T> dataOpt() {
        return Optional.ofNullable(data);
    }
}
