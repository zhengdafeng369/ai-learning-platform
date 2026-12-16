package com.ai.learning.modules.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotNull;

/**
 * 租户状态操作DTO（启用/禁用/续费/升级套餐）
 *
 * <p>历史遗留的「一个入参打多个操作」写法，当前服务端已拆成 enable / disable / renew /
 * upgradePackage 四个接口与各自 DTO，本类保留但不再被引用。
 */
@Data
@Schema(description = "租户状态操作请求")
public class TenantStatusDTO {

    @NotNull(message = "租户ID不能为空")
    @Schema(description = "租户ID", required = true)
    private Long id;

    @NotNull(message = "操作类型不能为空")
    @Schema(description = "操作类型：ENABLE-启用，DISABLE-禁用，RENEW-续费，UPGRADE-升级套餐", required = true)
    private String operation;

    @Schema(description = "目标套餐ID（续费/升级时必填）")
    private Long packageId;

    @Schema(description = "续费月数（续费时必填）")
    private Integer months;
}