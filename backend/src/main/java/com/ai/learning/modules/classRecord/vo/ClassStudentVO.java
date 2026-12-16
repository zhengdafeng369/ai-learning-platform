package com.ai.learning.modules.classRecord.vo;

import lombok.Data;

/**
 * 班级学生精简视图，仅含 ID 与姓名，用于点名、名单展示等轻量场景。
 *
 * <p>不要在此扩展业务字段：需要学生档案信息请使用学生模块的 VO。</p>
 */
@Data
public class ClassStudentVO {

    private Long studentId;

    private String studentName;
}