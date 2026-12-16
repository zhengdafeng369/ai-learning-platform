package com.ai.learning.modules.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 本人修改密码的入参。长度限制在 6~20 位（历史口径），与注册/重置密码使用的
 * RegistrationRules（至少 12 字符）不同，改动时需同步评估前端校验。
 */
@Data
@Schema(description = "修改密码请求")
public class ChangePasswordDTO {

    @NotBlank(message = "旧密码不能为空")
    @Schema(description = "旧密码", required = true)
    private String oldPassword;

    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 20, message = "新密码长度6-20位")
    @Schema(description = "新密码", required = true)
    private String newPassword;
}