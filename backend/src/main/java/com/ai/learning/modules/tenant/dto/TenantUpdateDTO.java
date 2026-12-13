package com.ai.learning.modules.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

/**
 * 租户编辑DTO
 */
@Data
@Schema(description = "租户编辑请求")
public class TenantUpdateDTO {

    @NotNull(message = "租户ID不能为空")
    @Schema(description = "租户ID", required = true, example = "1")
    private Long id;

    @NotBlank(message = "租户名称不能为空")
    @Size(max = 100, message = "租户名称长度不能超过100个字符")
    @Schema(description = "租户名称", required = true)
    private String tenantName;

    @Size(max = 50, message = "租户编码长度不能超过50个字符")
    @Schema(description = "租户编码")
    private String tenantCode;

    @Size(max = 50, message = "联系人长度不能超过50个字符")
    @Schema(description = "联系人")
    private String contactName;

    @Size(max = 20, message = "联系电话长度不能超过20个字符")
    @Schema(description = "联系电话")
    private String contactPhone;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过100个字符")
    @Schema(description = "联系邮箱")
    private String contactEmail;

    @Size(max = 255, message = "地址长度不能超过255个字符")
    @Schema(description = "地址")
    private String address;

    @Size(max = 50, message = "省份长度不能超过50个字符")
    @Schema(description = "省份")
    private String province;

    @Size(max = 50, message = "城市长度不能超过50个字符")
    @Schema(description = "城市")
    private String city;

    @Size(max = 50, message = "区县长度不能超过50个字符")
    @Schema(description = "区县")
    private String district;

    @Schema(description = "套餐ID")
    private Long packageId;

    @Schema(description = "状态（0禁用 1正常）")
    private Byte status;

    @Size(max = 500, message = "备注长度不能超过500个字符")
    @Schema(description = "备注")
    private String remark;
}