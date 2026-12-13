package com.ai.learning.modules.course.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class CourseScheduleVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long studentId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long teacherId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long classId;

    private String studentName;
    private String teacherName;
    private String className;
    private String courseName;
    private String courseType;
    private Integer weekDay;
    private String startTime;
    private String endTime;
    private BigDecimal hourlyRate;
    private String classroom;
    private String startDate;
    private String endDate;
    private Integer status;
    private LocalDate planDate;
    private String leaveStudentIds;
    private String latestLeaveStudentIds;
    private boolean timeChanged;
    private boolean teacherChanged;
    private boolean legacyAdjustment;
    private java.util.List<String> studentNames;
    private String operateReason;
    private String operateType;
    private LocalDateTime operateTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
    private Long operateBy;

    // 构造函数、getter和setter方法
}