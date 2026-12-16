package com.ai.learning.modules.role.query;

import lombok.Data;

/**
 * 角色分页查询条件：名称模糊、编码与状态精确。
 * 与 tenant 模块同名的 QueryParam 无任何关系，注意 import 不要串。
 */
@Data
public class QueryParam {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String roleName;
    private String roleCode;
    private Byte status;
}