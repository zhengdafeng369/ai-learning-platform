package com.ai.learning.modules.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

/**
 * 登录响应：前端需把 token 放到 {@code Authorization: Bearer <token>} 才能访问受保护接口。
 *
 * <p>role 是归一后的三种角色（ADMIN/TEACHER/STUDENT），userType 才是机构用户与独立用户的区分依据；
 * 前端按功能授权展示菜单时用的是 /api/permissions/me，而不是这里的 role。
 */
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