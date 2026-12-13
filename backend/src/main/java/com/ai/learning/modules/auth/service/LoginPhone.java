package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;

import java.util.regex.Pattern;

/** 登录、注册和找回密码共用大陆手机号格式。 */
public final class LoginPhone {
    public static final String REGEX = "1[3-9][0-9]{9}";
    private static final Pattern FORMAT = Pattern.compile(REGEX);

    private LoginPhone() {}

    public static String require(String value) {
        String phone = value == null ? "" : value.strip();
        if (!FORMAT.matcher(phone).matches()) throw new BusinessException("请输入有效的 11 位手机号");
        return phone;
    }
}
