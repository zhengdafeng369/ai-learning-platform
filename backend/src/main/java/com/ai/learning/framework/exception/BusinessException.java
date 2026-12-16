package com.ai.learning.framework.exception;

/**
 * 业务异常：用于表达「请求本身合法但业务规则不允许」的场景。
 * <p>
 * 由 {@code GlobalExceptionHandler} 统一捕获并转成 HTTP 400 + {@code Result{code=400, msg=异常信息}}，
 * 因此消息文案会直接展示给前端用户，需写得可读、不暴露内部实现与敏感数据。
 */
public class BusinessException extends RuntimeException {
    /**
     * @param message 面向用户的业务错误说明
     */
    public BusinessException(String message) {
        super(message);
    }
}