package com.ai.learning.modules.examResult.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 考试成绩汇总，便于快速查询和排名
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_exam_result")
@Schema(description = "考试成绩汇总，便于快速查询和排名")
public class ExamResult extends BaseEntity {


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
    private String studentCode;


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