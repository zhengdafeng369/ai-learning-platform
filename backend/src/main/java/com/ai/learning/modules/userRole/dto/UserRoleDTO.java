package com.ai.learning.modules.userRole.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 用户-角色关联的入参：给某个用户挂一个角色。
 * 关联表无租户字段，调用前需自行确认 userId 与 roleId 属于同一机构。
 */
@Data
@Schema(description = "DTO")
public class UserRoleDTO {

    private Long userId;
    private Long roleId;
}