package com.ai.learning.framework.response;

import lombok.Data;

/**
 * 统一响应包装：所有 HTTP 接口都返回该结构。
 * <p>
 * 约定：{@code code} 与 HTTP 状态码保持一致语义（200 成功、400 参数或业务校验失败、401 未登录、402 权益到期、
 * 403 无权限、429 频率限制、500 服务端错误），{@code msg} 可直接展示给用户，{@code data} 为业务数据。
 * 前端同时判断 HTTP 状态与 {@code code}，不要只依赖其中一处。
 *
 * @param <T> 业务数据类型
 */
@Data
public class Result<T> {

    private Integer code;

    private String msg;

    private T data;

    /**
     * 构造成功响应。
     *
     * @param data 业务数据，可为 null
     * @param <T>  业务数据类型
     * @return code=200、msg=success 的响应
     */
    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.setCode(200);
        result.setMsg("success");
        result.setData(data);
        return result;
    }

    /**
     * 构造无数据体的成功响应，适用于新增、删除等只需表达成功的接口。
     *
     * @param <T> 业务数据类型
     * @return data 为 null 的成功响应
     */
    public static <T> Result<T> success() {
        return success(null);
    }

    /**
     * 构造服务端失败响应，固定 code=500。
     * <p>
     * 仅用于无需区分状态码的通用失败场景；需要精确状态码时改用 {@link #error(int, String)}。
     *
     * @param msg 错误说明
     * @param <T> 业务数据类型
     * @return code=500 的响应
     */
    public static <T> Result<T> fail(String msg) {
        Result<T> result = new Result<>();
        result.setCode(500);
        result.setMsg(msg);
        return result;
    }

    /**
     * 构造指定状态码的失败响应，主要由全局异常处理器使用。
     *
     * @param i       业务码，应与 HTTP 状态码语义一致
     * @param message 错误说明，会直接展示给用户
     * @return 失败响应
     */
    public static Result<?> error(int i, String message) {
        Result<?> result = new Result<>();
        result.setCode(i);
        result.setMsg(message);
        return result;
    }
}