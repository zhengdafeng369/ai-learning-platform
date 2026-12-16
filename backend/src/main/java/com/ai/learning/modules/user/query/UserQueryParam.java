package com.ai.learning.modules.user.query;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 用户分页查询参数的历史定义，当前未被引用，实际使用 UserQueryDTO。
 *
 * <p>userType 的注释按数字编号描述，与库表里实际存储的字符串类型不一致，勿据此做判断。
 */
@Data
@Schema(description = "用户分页查询参数")
public class UserQueryParam {

    @Schema(description = "当前页码", defaultValue = "1")
    private Integer pageNum = 1;

    @Schema(description = "每页条数", defaultValue = "10")
    private Integer pageSize = 10;

    @Schema(description = "用户名（模糊查询）")
    private String userName;

    @Schema(description = "手机号（精确查询）")
    private String phone;

    @Schema(description = "状态：0-禁用，1-正常")
    private Byte status;

    @Schema(description = "用户类型：1学生 2家长 3老师 4机构管理员 5超级管理员 6销售")
    private String userType;
}