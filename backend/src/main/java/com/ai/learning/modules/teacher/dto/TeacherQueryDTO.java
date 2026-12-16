package com.ai.learning.modules.teacher.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 教师分页查询条件，空字段表示不参与筛选。
 *
 * <p>{@code subject} 为精确匹配（去空格），命中不到任何教师时直接返回空页，
 * 不会退化为全量查询。</p>
 */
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