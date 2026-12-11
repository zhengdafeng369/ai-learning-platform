package com.ai.learning.modules.classRecord.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("t_class_record")
public class ClassRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long scheduleId;
    private Long classId;
    private Long studentId;
    private String studentName;
    private Long teacherId;
    private Long orgId;
    private LocalDate courseDate;
    private Integer weekDay;
    private String startTime;
    private String endTime;
    private LocalDateTime actualStartTime;
    private LocalDateTime actualEndTime;
    private Integer actualDuration;
    private String teachingSummary;
    private String teachingProgress;
    private String keyPoints;
    private String difficultPoints;
    private String classroomFeedback;
    private String homeworkAssigned;
    private String teacherRemark;
    private Integer aiAnalysisStatus;
    private String recordingUrl;
    private String attachmentUrl;

    // 新增
    private String performance;
    private Integer homeworkDone;
    private String operateType;
    private String operateReason;
    private Long operateBy;
    private LocalDateTime operateTime;
    private LocalDate originalDate;
    private String originalStartTime;
    private String originalEndTime;
    private Long originalTeacherId;
    private String originalClassroom;
    private String rescheduleReason;
    private LocalDateTime rescheduleTime;

    private Integer status;
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String courseName;
    private LocalDate planDate;
    private BigDecimal hourlyRate;
    private LocalDateTime createdAt;

}