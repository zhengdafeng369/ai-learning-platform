package com.ai.learning.modules.examResult.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 考试成绩汇总查询条件。
 * <p>
 * 仅承载筛选条件，不做权限与租户过滤；按学生查询时必须限定机构范围。
 */
@Data
@Schema(description = "考试成绩汇总，便于快速查询和排名查询对象")
public class ExamResultQuery extends BaseQuery {


    /**
     * 汇总ID
     */
    @Schema(description = "汇总ID")
    private Long id;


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