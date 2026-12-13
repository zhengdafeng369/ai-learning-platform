package com.ai.learning.modules.attendanceRecord.entity;

import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 课程考勤记录表
 *
 * @author ph
 * @since 2026-05-11
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_attendance_record")
@Schema(description = "课程考勤记录表")
public class AttendanceRecord
extends BaseEntity {


    /**
     * 考勤ID
     */
    @Schema(description = "考勤ID")
    private Long id;


    /**
     * 排课ID
     */
    @Schema(description = "排课ID")
    private Long scheduleId;


    /**
     * 课程ID
     */
    @Schema(description = "课程ID")
    private Long courseId;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


    /**
     * 出勤状态：1、正常，2、迟到，3、缺勤，4、请假，5、早退
     */
    @Schema(description = "出勤状态：1、正常，2、迟到，3、缺勤，4、请假，5、早退")
    private Byte attendanceStatus;


    /**
     * 签到时间
     */
    @Schema(description = "签到时间")
    private LocalDateTime signInTime;


    /**
     * 签退时间
     */
    @Schema(description = "签退时间")
    private LocalDateTime signOutTime;


    /**
     * 请假原因
     */
    @Schema(description = "请假原因")
    private String leaveReason;


    /**
     * 教师备注
     */
    @Schema(description = "教师备注")
    private String teacherRemark;


    /**
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


}