package com.ai.learning.modules.auth.dto;

import lombok.Data;

/**
 * 登录请求参数。
 *
 * <p>applicationReceipt：入驻申请审批通过后的一次性回执，传了它就不使用前端手机号，
 * 而由服务端解析出对应管理员账号，避免申请期间手机号被篡改。
 * expectedUserId 由服务端写入、不参与反序列化，用于把登录限定在该账号上。
 */
@Data
public class LoginDTO {

    private String phone;

    private String password;

    private java.util.UUID applicationReceipt;

    @com.fasterxml.jackson.annotation.JsonIgnore
    private Long expectedUserId;
}