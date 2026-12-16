package io.github.alablan.stoneplus.common.exception;

import io.github.alablan.stoneplus.common.response.ResultCode;
import lombok.Getter;

import java.io.Serial;

/**
 * 业务异常.
 * <p>
 * 业务代码通过抛出此异常表达业务错误, 由 {@code GlobalExceptionHandler} 统一捕获并转换为 {@code Result.fail()}.
 *
 * @author Yanglf
 */
@Getter
public class BusinessException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final int code;
    private final ResultCode resultCode;

    public BusinessException(String message) {
        super(message);
        this.code = ResultCode.FAIL.getCode();
        this.resultCode = ResultCode.FAIL;
    }

    public BusinessException(ResultCode resultCode) {
        super(resultCode.getMessage());
        this.code = resultCode.getCode();
        this.resultCode = resultCode;
    }

    public BusinessException(ResultCode resultCode, String message) {
        super(message);
        this.code = resultCode.getCode();
        this.resultCode = resultCode;
    }

    public BusinessException(ResultCode resultCode, String message, Throwable cause) {
        super(message, cause);
        this.code = resultCode.getCode();
        this.resultCode = resultCode;
    }

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
        this.resultCode = ResultCode.FAIL;
    }
}
