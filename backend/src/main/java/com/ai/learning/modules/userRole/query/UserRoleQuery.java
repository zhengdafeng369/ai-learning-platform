package com.ai.learning.modules.userRole.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户-角色关联的早期查询对象：字段（userCode / roleCode / remark 等）在关联表上并无对应列，
 * 当前未被引用，不要在此扩展查询条件。
 */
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