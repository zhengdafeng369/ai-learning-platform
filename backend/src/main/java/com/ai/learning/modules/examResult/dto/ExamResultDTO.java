package com.ai.learning.modules.examResult.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 考试成绩汇总写入入参。
 * <p>
 * {@code ranking} 建议由服务端统一重算，前端提交的排名只作参考；{@code tenantId}、{@code deleted} 由服务端填充。
 */
@Data
@Schema(description = "考试成绩汇总，便于快速查询和排名DTO")
public class ExamResultDTO {


    /**
     * 考试活动ID
     */
    @Schema(description = "考试活动ID")
    private Long examActivityId;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


    /**
     * 总分
     */
    @Schema(description = "总分")
    private BigDecimal totalScore;


    /**
     * 正确率（百分比），如 85.50
     */
    @Schema(description = "正确率（百分比），如 85.50")
    private BigDecimal correctRate;


    /**
     * 班级排名
     */
    @Schema(description = "班级排名")
    private Integer ranking;


    /**
     * 提交批改完成时间
     */
    @Schema(description = "提交批改完成时间")
    private LocalDateTime submitTime;


}