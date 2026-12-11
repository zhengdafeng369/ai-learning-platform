package com.ai.learning.modules.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "登录响应")
public class LoginVO {

    @Schema(description = "JWT Token")
    private String token;

    @Schema(description = "用户ID")
    private Long userId;

    @Schema(description = "用户名")
    private String userName;

    @Schema(description = "用户角色")      // ← 确认有
    private String role;

    @Schema(description = "所属租户ID")    // ← 确认有
    private Long tenantId;

    @Schema(description = "所属机构名称")   // ← 确认有
    private String tenantName;

    @Schema(description = "用户类型")
    private String userType;
}