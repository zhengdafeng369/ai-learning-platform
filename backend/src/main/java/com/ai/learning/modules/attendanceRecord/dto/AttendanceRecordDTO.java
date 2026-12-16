package com.ai.learning.modules.attendanceRecord.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 课程考勤记录（t_attendance_record）的传输对象。
 *
 * <p>按「排课 + 学生」记录单次出勤结果与到课时间；课次级状态推进与薪资计算
 * 走上课记录模块，这里只承载考勤明细。</p>
 */
@Data
@Schema(description = "课程考勤记录表DTO")
public class AttendanceRecordDTO {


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


}