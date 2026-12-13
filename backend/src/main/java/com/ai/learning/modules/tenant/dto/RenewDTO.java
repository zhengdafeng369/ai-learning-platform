package com.ai.learning.modules.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;

/**
 * 续费请求DTO
 */
@Data
@Schema(description = "续费请求")
public class RenewDTO {

    @Schema(description = "租户ID（由Controller设置）", hidden = true)
    private Long tenantId;

    @NotNull(message = "续费月数不能为空")
    @Min(value = 1, message = "续费月数至少为1个月")
    @Schema(description = "续费月数", required = true, example = "12")
    private Integer months;

    @Schema(description = "备注", example = "年付优惠")
    private String remark;
}