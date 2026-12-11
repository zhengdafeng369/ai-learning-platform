package com.ai.learning.modules.userRole.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "查询对象")
public class UserRoleQuery extends BaseQuery {


    /**
     * 
     */
    @Schema(description = "")
    private Long id;


    /**
     * 
     */
    @Schema(description = "")
    private String userCode;


    /**
     * 
     */
    @Schema(description = "")
    private String roleCode;


    /**
     * 
     */
    @Schema(description = "")
    private String remark;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


}