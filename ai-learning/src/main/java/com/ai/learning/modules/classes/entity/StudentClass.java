package com.ai.learning.modules.classes.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("t_class")
public class StudentClass {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String className;
    private String classCode;
    private String gradeCode;
    private Integer classType;
    private Long headTeacherCode;
    private Long assistantTeacherCode;
    private Integer maxStudentCount;
    private Integer currentStudentCount;
    private LocalDate startDate;
    private LocalDate endDate;
    private String classSchedule;
    private String classroom;
    private String coverImage;
    private String description;
    private Integer status;
    private Long tenantId;
    private String courseName;
    private String courseType;

    /** 班主任带班费 */
    private BigDecimal classFee;
    /** 任课老师课时费 */
    private BigDecimal hourlyRate;
    @TableLogic
    private Integer deleted;
    private String remark;
    private Long createBy;
    private LocalDateTime createTime;
    private Long updateBy;
    private LocalDateTime updateTime;
}