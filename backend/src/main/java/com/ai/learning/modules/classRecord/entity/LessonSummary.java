package com.ai.learning.modules.classRecord.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("t_lesson_summary")
public class LessonSummary {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long scheduleId;
    private Long classId;
    private LocalDate courseDate;
    private String teachingSummary;
    private String homeworkAssigned;
    private String teacherRemark;
    private Integer status;
    private Long tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}