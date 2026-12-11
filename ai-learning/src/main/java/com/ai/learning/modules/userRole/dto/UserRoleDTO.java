package com.ai.learning.modules.userRole.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "DTO")
public class UserRoleDTO {

    private Long userId;
    private Long roleId;
}