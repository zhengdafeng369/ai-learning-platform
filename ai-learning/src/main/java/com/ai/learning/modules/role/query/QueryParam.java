package com.ai.learning.modules.role.query;

import lombok.Data;

@Data
public class QueryParam {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String roleName;
    private String roleCode;
    private Byte status;
}