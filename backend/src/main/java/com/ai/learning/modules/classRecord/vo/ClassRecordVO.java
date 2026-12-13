package com.ai.learning.modules.classRecord.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class ClassRecordVO {
    private Long id;
    private Long classId;
    private String className;
    private Long studentId;
    private String studentName;
    private Long teacherId;
    private String teacherName;

    // ----- 课程信息 -----
    private String courseName;       // 新增：课程名称

    // ----- 时间相关 -----
    private LocalDate courseDate;
    private Integer weekDay;
    private String startTime;
    private String endTime;
    private LocalDateTime actualStartTime;
    private LocalDateTime actualEndTime;
    private Integer actualDuration;
    private Double duration;         // 新增：课时长（小时），前端需要 Number

    // ----- 教学内容与作业 -----
    private String content;          // 新增：对应教学总结 (teachingSummary)
    private String homework;         // 新增：对应布置的作业 (homeworkAssigned)
    private String remark;           // 备注（已有）

    // ----- 表现与作业完成情况 -----
    private String performance;
    private Integer homeworkDone;

    // ----- 状态与操作记录 -----
    private Integer status;
    private String statusText;       // 保留 getter 动态计算
    private String operateType;
    private String operateReason;
    private String operateByName;
    private LocalDateTime operateTime;

    // ----- 调课相关（保留，若有需要）-----
    private LocalDate originalDate;
    private String originalStartTime;
    private String originalEndTime;
    private String originalTeacherName;
    private String originalClassroom;
    private String rescheduleReason;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    // statusText 动态生成
    public String getStatusText() {
        if (status == null) return "未知";
        return switch (status) {
            case 0 -> "待上课";
            case 1 -> "已签到";
            case 2 -> "已完成";
            case 3 -> "课程取消";
            case 4 -> "学生请假";
            case 5 -> "待调课或取消";
            case 6 -> "缺勤";
            default -> "未知";
        };
    }
}