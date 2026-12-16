package com.ai.learning.modules.tenant.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import javax.validation.constraints.*;
import java.time.LocalDateTime;

/**
 * 租户新增DTO
 *
 * <p>一次请求同时开通机构与其管理员账号：contactPhone 既是机构联系电话也是管理员登录手机号（唯一），
 * adminUserName 为空时取 contactName，adminPassword 会按注册密码规则校验后加密存储。
 * 各项容量上限不在此传入，统一由 packageId 对应套餐决定。
 */
@Data
@Schema(description = "租户新增请求")
public class TenantCreateDTO {

    @NotBlank(message = "租户名称不能为空")
    @Size(max = 100, message = "租户名称长度不能超过100个字符")
    @Schema(description = "租户名称", required = true, example = "金水区某某辅导班")
    private String tenantName;

    @Size(max = 50, message = "租户编码长度不能超过50个字符")
    @Schema(description = "租户编码（可选，不填自动生成）")
    private String tenantCode;

    @Size(max = 50, message = "联系人长度不能超过50个字符")
    @Schema(description = "联系人")
    private String contactName;

    @Size(max = 20, message = "联系电话长度不能超过20个字符")
    @Schema(description = "联系电话")
    @NotBlank(message = "请输入管理员登录手机号")
    @Pattern(regexp = "1[3-9][0-9]{9}", message = "手机号格式不正确")
    private String contactPhone;

    private String adminUserName;
    private String adminPassword;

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

    @NotNull(message = "套餐ID不能为空")
    @Schema(description = "套餐ID", required = true, example = "1")
    private Long packageId;

    @Schema(description = "备注")
    @Size(max = 500, message = "备注长度不能超过500个字符")
    private String remark;
}