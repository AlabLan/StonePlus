package io.github.alablan.stoneplus.common.exception;

import io.github.alablan.stoneplus.auth.exception.ForbiddenException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;
import java.util.StringJoiner;

/**
 * 全局异常处理器.
 * <p>
 * 统一将异常翻译为 {@link Result}, 避免错误信息泄露内部细节.
 *
 * @author Yanglf
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 业务异常.
     * <p>
     * 特殊处理 {@link ForbiddenException} — v3 起 403 响应 data 携带当前用户的角色码列表
     * (casbin g 行权威, 多角色), 前端可基于角色集决定跳页 / 弹窗.
     * 其它业务异常保持现有 {@code Result.fail(code, message)} 行为.
     */
    @ExceptionHandler(BusinessException.class)
    public Result<Object> handleBusiness(BusinessException e, HttpServletRequest request) {
        log.warn("[业务异常] {} {} -> code={}, msg={}",
                request.getMethod(), request.getRequestURI(), e.getCode(), e.getMessage());
        if (e instanceof ForbiddenException fe && fe.getRoles() != null) {
            return new Result<>(
                    e.getCode(),
                    e.getMessage(),
                    Map.of("roles", fe.getRoles()),
                    System.currentTimeMillis()
            );
        }
        return Result.fail(e.getCode(), e.getMessage());
    }

    /** 参数校验异常 (@RequestBody) */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValidation(MethodArgumentNotValidException e) {
        StringJoiner joiner = new StringJoiner("; ");
        for (FieldError fe : e.getBindingResult().getFieldErrors()) {
            joiner.add(fe.getField() + ": " + fe.getDefaultMessage());
        }
        String msg = joiner.toString();
        log.warn("[参数校验失败] {}", msg);
        return Result.fail(ResultCode.VALIDATION_ERROR.getCode(), msg);
    }

    /** 参数绑定异常 (表单) */
    @ExceptionHandler(BindException.class)
    public Result<Void> handleBind(BindException e) {
        StringJoiner joiner = new StringJoiner("; ");
        e.getBindingResult().getFieldErrors().forEach(fe ->
                joiner.add(fe.getField() + ": " + fe.getDefaultMessage()));
        return Result.fail(ResultCode.VALIDATION_ERROR.getCode(), joiner.toString());
    }

    /** 单参数校验异常 */
    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraint(ConstraintViolationException e) {
        StringJoiner joiner = new StringJoiner("; ");
        for (ConstraintViolation<?> cv : e.getConstraintViolations()) {
            joiner.add(cv.getPropertyPath() + ": " + cv.getMessage());
        }
        return Result.fail(ResultCode.VALIDATION_ERROR.getCode(), joiner.toString());
    }

    /** 缺少必填参数 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParam(MissingServletRequestParameterException e) {
        return Result.fail(ResultCode.BAD_REQUEST.getCode(),
                "缺少必填参数: " + e.getParameterName());
    }

    /** 请求方法不允许 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(Result.fail(ResultCode.METHOD_NOT_ALLOWED));
    }

    /**
     * multipart 上传超限 — Spring 把 Tomcat 的 SizeLimitExceededException 包装成
     * {@link MaxUploadSizeExceededException} 抛出. 不拦会掉进 Throwable 兜底变成
     * "[系统异常]" 500, 前端只能显示莫名的失败文案; 映射到 FILE_TOO_LARGE (30_119)
     * 走友好码链路. 注意 warn 级别即可 — 这是用户行为不是系统故障.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> handleMaxUploadSize(MaxUploadSizeExceededException e, HttpServletRequest request) {
        log.warn("[上传超限] {} {}", request.getMethod(), request.getRequestURI());
        return Result.fail(ResultCode.FILE_TOO_LARGE.getCode(),
                "上传内容超过服务端允许上限, 请压缩拆分后重试");
    }

    /** 兜底 - 未知异常 */
    @ExceptionHandler(Throwable.class)
    public Result<Void> handleUnknown(Throwable e, HttpServletRequest request) {
        log.error("[系统异常] {} {}", request.getMethod(), request.getRequestURI(), e);
        return Result.fail(ResultCode.INTERNAL_ERROR.getCode(),
                "系统繁忙, 请稍后重试: " + e.getClass().getSimpleName());
    }
}
