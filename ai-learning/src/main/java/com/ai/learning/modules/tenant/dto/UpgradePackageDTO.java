package com.ai.learning.modules.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotNull;

/**
 * 升级套餐请求DTO
 */
@Data
@Schema(description = "升级套餐请求")
public class UpgradePackageDTO {

    @Schema(description = "租户ID（由Controller设置）", hidden = true)
    private Long tenantId;

    @NotNull(message = "目标套餐ID不能为空")
    @Schema(description = "目标套餐ID", required = true, example = "2")
    private Long targetPackageId;

    @Schema(description = "备注", example = "从体验版升级到标准版")
    private String remark;
}