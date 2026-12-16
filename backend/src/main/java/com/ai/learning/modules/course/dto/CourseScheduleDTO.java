package com.ai.learning.modules.course.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 排课（t_course_schedule）的提交对象，新增、编辑与状态流转共用。
 *
 * <p>按用途可分为三段：基础排课字段（学生/教师/班级、星期与时间段）、
 * 状态字段 {@code status}，以及操作字段 {@code operateType}/
 * {@code operateReason}/{@code leaveStudentIds}/{@code replaceLeaveStudents}。
 * 带 {@code operateType} 时由服务端走状态机流转，不带时按普通编辑处理。</p>
 *
 * <p>注意：{@code startDate}/{@code endDate}/{@code startTime}/{@code endTime}
 * 均为字符串，由 Service 解析成对应类型，格式非法会抛业务异常。</p>
 */
@Data
public class CourseScheduleDTO {
    private Long id;
    private Long studentId;
    private Long teacherId;
    private Long classId;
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
    // 操作相关
    private String leaveStudentIds;
    private boolean replaceLeaveStudents;
    private String operateReason;
    private String operateType;

}