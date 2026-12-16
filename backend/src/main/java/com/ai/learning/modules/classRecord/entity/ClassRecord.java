package com.ai.learning.modules.classRecord.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 上课记录实体，对应 t_class_record，按「课次 × 学生」一条记录。
 *
 * <p>{@code status} 用于区分出勤结果（正常上课、请假、缺席等），只有正常完成的记录
 * 才计入课时与教师薪资；{@code deleted} 为逻辑删除标记，统计类查询必须过滤。</p>
 *
 * <p>调课快照字段（{@code originalDate}/{@code originalStartTime}/{@code originalEndTime}/
 * {@code originalTeacherId}/{@code originalClassroom}）与操作字段
 * （{@code operateType}/{@code operateReason}/{@code rescheduleReason} 等）
 * 记录变更前状态与变更原因，用于追溯，不要在普通编辑中覆盖。</p>
 *
 * <p>{@code planDate}/{@code courseName}/{@code hourlyRate} 是冗余快照，
 * 保证课次被调整后历史记录仍可独立核算。</p>
 */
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