package com.ai.learning.modules.tenant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;

/**
 * 租户分页查询条件的早期版本，仅支持页码、租户名称、联系人与状态。
 *
 * <p>当前平台侧机构列表使用字段更全的 {@link com.ai.learning.modules.tenant.dto.TenantQueryDTO}，
 * 本类保留仅为兼容既有引用，新增查询条件请优先加到 TenantQueryDTO。
 */
@Data
@Schema(description = "租户分页查询参数")
public class QueryParam {

    @NotNull(message = "当前页码不能为空")
    @Min(value = 1, message = "当前页码最小为1")
    @Schema(description = "当前页码", defaultValue = "1")
    private Integer pageNum = 1;

    @NotNull(message = "每页条数不能为空")
    @Min(value = 1, message = "每页条数最小为1")
    @Schema(description = "每页条数", defaultValue = "10")
    private Integer pageSize = 10;

    @Schema(description = "租户名称（模糊查询）")
    private String tenantName;

    @Schema(description = "联系人（模糊查询）")
    private String contactName;

    @Schema(description = "状态：0-禁用，1-正常")
    private Byte status;
}