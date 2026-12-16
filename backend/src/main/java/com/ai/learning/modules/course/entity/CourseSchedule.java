package com.ai.learning.modules.course.entity;

import com.ai.learning.framework.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 排课实体，对应 t_course_schedule，是课时、上课记录与教师薪资的计算源头。
 *
 * <p>状态机：0 待上课、1 已签到、2 已取消、3 旧待定（历史遗留，需先调课或取消）、
 * 4 已完成。状态只能经由 Service 的状态流转方法推进，直接改字段会绕过校验。</p>
 *
 * <p>请假名单有两个字段：{@code leaveStudentIds} 是本次课次累计的请假学生集合，
 * 参与上课记录与薪资扣减；{@code latestLeaveStudentIds} 只保留最近一次操作涉及的
 * 学生，用于页面回显与「本次请假」提示，不参与结算。</p>
 *
 * <p>调课相关快照字段（{@code originalPlanDate}/{@code originalStartTime}/
 * {@code originalEndTime}/{@code originalTeacherId}/{@code legacyAdjustment}）
 * 记录调课前的原始值，用于追溯与冲突判断，业务代码不要随手覆盖。</p>
 */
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