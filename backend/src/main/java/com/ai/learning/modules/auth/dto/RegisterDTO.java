package com.ai.learning.modules.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 注册参数的历史定义（角色编码 + 账号 + 密码 + 基本资料）。
 *
 * <p>当前对外注册走 {@link com.ai.learning.modules.auth.service.AccountRecovery.Registration}，
 * 本类仅配合 AuthConvert 做实体转换，新增注册字段请改 Registration，不要只加在这里。
 */
@Data
public class RegisterDTO {

    /**
     * 角色编码
     */
    @Schema(description = "角色编码")
    private String roleCode;

    /**
     * 登录账号
     */
    @Schema(description = "登录账号")
    private String userName;


    /**
     * 密码
     */
    @Schema(description = "密码")
    private String password;


    /**
     * 性别 0、未知 1、男 2、女
     */
    @Schema(description = "性别 0、未知 1、男 2、女")
    private Byte gender;


    /**
     * 生日
     */
    @Schema(description = "生日")
    private LocalDate birthday;


    /**
     * 手机号
     */
    @Schema(description = "手机号")
    private String phone;


    /**
     * 邮箱
     */
    @Schema(description = "邮箱")
    private String email;

}