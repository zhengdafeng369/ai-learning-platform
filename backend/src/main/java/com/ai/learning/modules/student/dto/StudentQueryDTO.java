package com.ai.learning.modules.student.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 学生列表查询条件：姓名模糊、手机号精确，年级与身份证为精确匹配。
 * 身份证筛选仅对机构管理员生效，教师查询时该条件会被忽略。
 */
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