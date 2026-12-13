package com.ai.learning.modules.student.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "学生查询条件")
public class StudentQueryDTO {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String userName;
    private String phone;
    private String idCard;
    private String grade;
    private Integer status;
}