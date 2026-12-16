package com.ai.learning.modules.course.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 排课列表与详情共用的出参视图。
 *
 * <p>除实体字段外还冗余了 {@code studentName}/{@code teacherName}/{@code className}
 * 等展示名，避免前端二次查询；所有 ID 字段序列化为字符串，防止前端 JS
 * 精度丢失。计划页会额外填充名单与高亮标记，因此同一课次在不同接口里
 * 返回的字段可能不是全集，前端需按需判空。</p>
 */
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