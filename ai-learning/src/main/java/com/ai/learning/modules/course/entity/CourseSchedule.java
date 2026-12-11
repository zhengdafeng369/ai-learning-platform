package com.ai.learning.modules.course.entity;

import com.ai.learning.framework.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("t_course_schedule")
public class CourseSchedule extends BaseEntity {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long studentId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long teacherId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long classId;
    private String courseName;
    private String courseType;
    private Integer weekDay;
    private String startTime;
    private String endTime;
    private BigDecimal hourlyRate;
    private String classroom;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer status;
    private LocalDate planDate;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String leaveStudentIds;
    private String latestLeaveStudentIds;
    private LocalDate originalPlanDate;
    private String originalStartTime;
    private String originalEndTime;
    private Long originalTeacherId;
    private Boolean legacyAdjustment;
    private String operateReason;
    private String operateType;
    private LocalDateTime operateTime;
    private Long operateBy;
}