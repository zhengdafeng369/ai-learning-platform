package com.ai.learning.modules.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 用户列表查询条件：用户名模糊、手机号精确；role 传 ADMIN 时会同时匹配三种管理员写法，
 * userType 传 INSTITUTION / INDEPENDENT 时按分组匹配（兼容历史取值）。
 *
 * <p>仅平台超级管理员的用户管理页使用，查询本身不带租户条件，会跨机构返回数据。
 */
@Data
@Schema(description = "用户查询条件")
public class UserQueryDTO {

    @Schema(description = "页码", example = "1")
    private Integer pageNum = 1;

    @Schema(description = "每页条数", example = "10")
    private Integer pageSize = 10;

    @Schema(description = "用户名")
    private String userName;

    @Schema(description = "手机号")
    private String phone;

    @Schema(description = "角色")
    private String role;

    @Schema(description = "用户类型")
    private String userType;

    @Schema(description = "状态：1-正常 0-禁用")
    private Integer status;

    @Schema(description = "科目")
    private String subject;
}