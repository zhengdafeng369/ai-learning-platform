package com.ai.learning.modules.classRecord.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 课次级课堂总结实体，对应 t_lesson_summary，一个排课一条。
 *
 * <p>与 {@link ClassRecord} 的区别：上课记录按学生逐条记录出勤与表现，
 * 本表记录整节课的统一总结、作业与教师备注，避免同一份文字在每名学生记录中重复。
 * 保存时需按 {@code scheduleId} + {@code tenantId} 定位，防止跨机构覆盖。</p>
 */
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