package com.ai.learning.modules.teacher.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "教师查询条件")
public class TeacherQueryDTO {
    private Integer pageNum = 1;
    private Integer pageSize = 10;
    private String userName;
    private Long teacherId;
    private String phone;
    private String subject;
    private Integer status;
}