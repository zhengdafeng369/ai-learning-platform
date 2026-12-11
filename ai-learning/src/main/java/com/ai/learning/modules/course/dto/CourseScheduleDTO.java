package com.ai.learning.modules.course.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;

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