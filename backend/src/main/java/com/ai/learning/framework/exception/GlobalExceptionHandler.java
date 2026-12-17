package com.ai.learning.framework.exception;

import com.ai.learning.framework.log.LogHelper;
import com.ai.learning.framework.log.TraceContext;
import com.ai.learning.framework.response.Result;
import lombok.extern.slf4j.Slf4j;
import org.apache.tomcat.util.http.fileupload.impl.FileSizeLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.SizeLimitExceededException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

import org.springframework.web.multipart.MaxUploadSizeExceededException;

import javax.servlet.http.HttpServletRequest;
import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.util.stream.Collectors;

/**
 * 全局异常处理器
 * 统一处理系统中的各种异常，并记录详细的异常日志
 *
 * 返回约定：响应体统一为 {@link Result}，其中 code 与 HTTP 状态码保持同一语义
 * （400 参数或业务校验失败、401 未登录、402 权益到期、403 无权限、404 路由不存在、
 * 405 方法不支持、413 上传超限、429 频率限制、500 服务端错误），msg 可直接展示给用户。
 * 5xx 场景只回通用文案，真实堆栈只进日志，并带上 traceId 便于排查。
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常
     */
    @ExceptionHandler(BusinessException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleBusinessException(BusinessException e, HttpServletRequest request) {
        String errorMsg = e.getMessage();
        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[业务异常] uri={}, traceId={}, error={}", uri, traceId, errorMsg);

        return Result.error(400, errorMsg);
    }

    /**
     * 处理上传体积超限，区分「单个文件超限」与「本次上传总量超限」两种情况再给出可操作提示。
     * <p>
     * 上限值来自 Multipart 配置，取 Tomcat 解析出的实际允许字节数换算成 MB 展示，避免文案与实际配置不一致。
     * 单文件上限对图片与作业文档同时生效，图片另有 {@code UploadImage} 的 5 MB 业务校验。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public Result<?> handleUploadTooLarge(MaxUploadSizeExceededException error, HttpServletRequest request) {
        Throwable cause = error.getMostSpecificCause();
        String limit = "上传内容超过大小限制，请压缩文件或分批提交";
        if (cause instanceof FileSizeLimitExceededException file) {
            limit = "单个文件超过大小限制（最多 " + formatUploadLimit(file.getPermittedSize()) + "），请压缩后重新上传";
        } else if (cause instanceof SizeLimitExceededException total) {
            limit = "本次上传的文件总大小超过限制（单次最多 "
                    + formatUploadLimit(total.getPermittedSize()) + "），请压缩文件或分批提交";
        }
        LogHelper.warn("[上传超限] uri={}, traceId={}, error={}", request.getRequestURI(), TraceContext.getTraceId(), limit);
        return Result.error(413, limit);
    }

    private static String formatUploadLimit(long bytes) {
        long megabyte = 1024L * 1024L;
        return bytes % megabyte == 0 ? bytes / megabyte + " MB" : bytes + " 字节";
    }

    /**
     * 处理接口访问频率超限（如短信验证码、登录重试），返回 429 并透出业务给定的等待提示。
     */
    @ExceptionHandler(com.ai.learning.modules.auth.service.AuthLimits.LimitExceeded.class)
    @ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
    public Result<?> handleRateLimit(com.ai.learning.modules.auth.service.AuthLimits.LimitExceeded e) {
        return Result.error(429, e.getMessage());
    }

    /**
     * 处理参数校验异常（@Valid）
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleValidationException(MethodArgumentNotValidException e, HttpServletRequest request) {
        String errorMessage = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[参数校验异常] uri={}, traceId={}, fieldErrors={}", uri, traceId, errorMessage);

        return Result.error(400, "参数校验失败：" + errorMessage);
    }

    /**
     * 处理绑定异常
     */
    @ExceptionHandler(BindException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleBindException(BindException e, HttpServletRequest request) {
        String errorMessage = e.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[绑定异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(400, "参数绑定失败：" + errorMessage);
    }

    /**
     * 处理约束违反异常（@Validated）
     */
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleConstraintViolationException(ConstraintViolationException e, HttpServletRequest request) {
        String errorMessage = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.joining("; "));

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[约束违反异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(400, "参数校验失败：" + errorMessage);
    }

    /**
     * 处理缺少请求参数异常
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMissingParameterException(MissingServletRequestParameterException e, HttpServletRequest request) {
        String errorMessage = String.format("缺少必需参数：%s", e.getParameterName());

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[缺少参数异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(400, errorMessage);
    }

    /**
     * 处理参数类型不匹配异常
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleTypeMismatchException(MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        String errorMessage = String.format("参数类型错误：%s 应为 %s 类型",
                e.getName(), e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "未知");

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[参数类型异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(400, errorMessage);
    }

    /**
     * 处理HTTP请求方法不支持异常
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public Result<?> handleMethodNotSupportedException(HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
        String errorMessage = String.format("不支持的请求方法：%s，支持的方法：%s",
                e.getMethod(), String.join(", ", e.getSupportedMethods()));

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[请求方法异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(405, errorMessage);
    }

    /**
     * 处理请求体读取异常
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMessageNotReadableException(HttpMessageNotReadableException e, HttpServletRequest request) {
        String errorMessage = "请求体格式错误或缺失";

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[请求体异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(400, errorMessage);
    }

    /**
     * 处理404异常
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<?> handleNotFoundException(NoHandlerFoundException e, HttpServletRequest request) {
        String errorMessage = String.format("请求的接口不存在：%s %s", e.getHttpMethod(), e.getRequestURL());

        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.warn("[404异常] uri={}, traceId={}, error={}", uri, traceId, errorMessage);

        return Result.error(404, errorMessage);
    }

    /**
     * 处理运行时异常
     */
    @ExceptionHandler(RuntimeException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<?> handleRuntimeException(RuntimeException e, HttpServletRequest request) {
        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.error("[运行时异常] uri={}, traceId={}, error={}", uri, traceId, e.getMessage(), e);

        return Result.error(500, "系统内部错误，请联系管理员");
    }

    /**
     * 处理所有未捕获的异常
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<?> handleException(Exception e, HttpServletRequest request) {
        String uri = request.getRequestURI();
        String traceId = TraceContext.getTraceId();

        LogHelper.error("[系统异常] uri={}, traceId={}, error={}", uri, traceId, e.getMessage(), e);

        return Result.error(500, "系统错误，请联系管理员");
    }
}
