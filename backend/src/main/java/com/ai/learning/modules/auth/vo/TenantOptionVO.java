package com.ai.learning.modules.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "机构选项")
public class TenantOptionVO {

    @Schema(description = "机构ID")
    private Long id;

    @Schema(description = "机构名称")
    private String tenantName;
}