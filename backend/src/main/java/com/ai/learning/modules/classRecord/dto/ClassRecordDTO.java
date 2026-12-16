package com.ai.learning.modules.classRecord.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 上课记录（t_class_record）的提交对象，用于签到、下课与课堂反馈维护。
 *
 * <p>一次上课对应「一个课次 × 一名学生」的记录，因此 {@code scheduleId} 是核心关联键；
 * 实际上下课时间用于计算课时与教师薪资，{@code actualDuration} 为分钟数，
 * 若非空会覆盖由时间差推算的结果。</p>
 *
 * <p>AI 与录播相关字段（{@code aiAnalysisStatus}/{@code recordingUrl}/{@code attachmentUrl}）
 * 仅作存储与展示，状态流转不依赖它们。</p>
 */
@Data
@Schema(description = "上课记录表DTO")
public class ClassRecordDTO {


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
     * 授课老师ID
     */
    @Schema(description = "授课老师ID")
    private Long teacherId;


    /**
     * 机构ID
     */
    @Schema(description = "机构ID")
    private Long orgId;


    /**
     * 实际上课时间
     */
    @Schema(description = "实际上课时间")
    private LocalDateTime actualStartTime;


    /**
     * 实际下课时间
     */
    @Schema(description = "实际下课时间")
    private LocalDateTime actualEndTime;


    /**
     * 实际课时(分钟)
     */
    @Schema(description = "实际课时(分钟)")
    private Integer actualDuration;


    /**
     * 课堂总结
     */
    @Schema(description = "课堂总结")
    private String teachingSummary;


    /**
     * 教学进度
     */
    @Schema(description = "教学进度")
    private String teachingProgress;


    /**
     * 课堂重点
     */
    @Schema(description = "课堂重点")
    private String keyPoints;


    /**
     * 课堂难点
     */
    @Schema(description = "课堂难点")
    private String difficultPoints;


    /**
     * 课堂反馈
     */
    @Schema(description = "课堂反馈")
    private String classroomFeedback;


    /**
     * 布置作业
     */
    @Schema(description = "布置作业")
    private String homeworkAssigned;


    /**
     * 教师备注
     */
    @Schema(description = "教师备注")
    private String teacherRemark;


    /**
     * AI分析状态：0、未分析，1、已分析 
     */
    @Schema(description = "AI分析状态：0、未分析，1、已分析 ")
    private Byte aiAnalysisStatus;


    /**
     * 课堂录播地址
     */
    @Schema(description = "课堂录播地址")
    private String recordingUrl;


    /**
     * 课件附件
     */
    @Schema(description = "课件附件")
    private String attachmentUrl;


}