package com.ai.learning.modules.tenant.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 平台侧机构列表的查询条件：机构名称模糊匹配，编码/联系电话/省市精确匹配，可叠加到期时间与创建时间区间。
 *
 * <p>页码与条数的兜底在 getter 里做（null 或小于 1 时回落为 1 / 10），Controller 直接用即可。
 */
@Data
@Schema(description = "租户查询条件")
public class TenantQueryDTO {

    /** 页码（默认1） */
    @Schema(description = "页码", example = "1")
    private Integer pageNum = 1;

    /** 每页条数（默认10） */
    @Schema(description = "每页条数", example = "10")
    private Integer pageSize = 10;

    /** 租户名称（模糊查询） */
    @Schema(description = "租户名称")
    private String tenantName;

    /** 租户编码（精确查询） */
    @Schema(description = "租户编码")
    private String tenantCode;

    /** 联系人电话（精确查询） */
    @Schema(description = "联系人电话")
    private String contactPhone;

    /** 状态 */
    @Schema(description = "状态：1-正常，0-禁用，2-到期")
    private Byte status;

    /** 套餐ID */
    @Schema(description = "套餐ID")
    private Long packageId;

    /** 省份 */
    @Schema(description = "省份")
    private String province;

    /** 城市 */
    @Schema(description = "城市")
    private String city;

    /** 到期时间-起 */
    @Schema(description = "到期时间范围-起始")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime expireTimeStart;

    /** 到期时间-止 */
    @Schema(description = "到期时间范围-结束")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime expireTimeEnd;

    /** 创建时间-起 */
    @Schema(description = "创建时间范围-起始")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeStart;

    /** 创建时间-止 */
    @Schema(description = "创建时间范围-结束")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTimeEnd;

    public Integer getPageNum() {
        return pageNum == null || pageNum < 1 ? 1 : pageNum;
    }

    public Integer getPageSize() {
        return pageSize == null || pageSize < 1 ? 10 : pageSize;
    }
}