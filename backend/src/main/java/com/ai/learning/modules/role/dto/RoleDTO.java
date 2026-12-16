package com.ai.learning.modules.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

/**
 * 角色新增/编辑入参：id 为空是新增、非空是编辑。
 * roleCode 是删除校验的依据，改名可以，改编码不会回溯已分配该编码的用户。
 */
@Data
@Schema(description = "角色DTO")
public class RoleDTO {
    private Long id;
    @NotBlank(message = "角色名称不能为空")
    private String roleName;
    @NotBlank(message = "角色编码不能为空")
    private String roleCode;
    @NotNull(message = "状态不能为空")
    private Byte status;
    private String remark;
}