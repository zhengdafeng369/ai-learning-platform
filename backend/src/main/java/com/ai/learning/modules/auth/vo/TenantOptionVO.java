package com.ai.learning.modules.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 注册页机构下拉项，只暴露机构 ID 与名称。
 *
 * <p>属于公开接口的返回体，禁止在此追加联系方式、地址等内部字段。
 */
@Data
@Schema(description = "机构选项")
public class TenantOptionVO {

    @Schema(description = "机构ID")
    private Long id;

    @Schema(description = "机构名称")
    private String tenantName;
}