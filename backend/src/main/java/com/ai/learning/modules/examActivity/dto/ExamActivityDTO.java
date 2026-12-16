package com.ai.learning.modules.examActivity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 考试活动写入入参。
 * <p>
 * {@code status} 只在特定流转时使用，不要用它「跳过」批改流程直接置为已完成；
 * {@code tenantId}、{@code deleted} 由服务端填充，前端传入无效。
 */
@Data
@Schema(description = "考试活动表，代表一次考试或一套试卷的元数据DTO")
public class ExamActivityDTO {


    /**
     * 活动标题，如“2026年春季期中考试-数学”
     */
    @Schema(description = "活动标题，如“2026年春季期中考试-数学”")
    private String title;


    /**
     * 科目，如“数学”
     */
    @Schema(description = "科目，如“数学”")
    private String subject;


    /**
     * 创建教师ID，关联用户表
     */
    @Schema(description = "创建教师ID，关联用户表")
    private Long teacherId;


    /**
     * 标准试卷图片/PDF存储路径，如“/uploads/exam/101/paper/paper.pdf”
     */
    @Schema(description = "标准试卷图片/PDF存储路径，如“/uploads/exam/101/paper/paper.pdf”")
    private String paperPath;


    /**
     * 试卷总分，自动由所有题目分值累加得到，示例：100.00
     */
    @Schema(description = "试卷总分，自动由所有题目分值累加得到，示例：100.00")
    private BigDecimal totalScore;


    /**
     * 考试开始时间，示例：2026-06-01 08:00:00
     */
    @Schema(description = "考试开始时间，示例：2026-06-01 08:00:00")
    private LocalDateTime startTime;


    /**
     * 考试结束时间，示例：2026-06-01 10:00:00
     */
    @Schema(description = "考试结束时间，示例：2026-06-01 10:00:00")
    private LocalDateTime endTime;


    /**
     * 状态：0-未开始，1-进行中，2-批改中，3-已完成
     */
    @Schema(description = "状态：0-未开始，1-进行中，2-批改中，3-已完成")
    private Byte status;


}