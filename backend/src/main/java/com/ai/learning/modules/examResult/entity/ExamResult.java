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
 * <p>唯一性与口径：一条记录对应「一个考试活动 + 一个学生」，重复汇总必须更新同一行而不是追加；
 * {@code studentCode} 存学生编码而非用户主键；{@code totalScore} 为卷面总分，{@code correctRate} 为 0–100 的正确率百分比，
 * {@code ranking} 是班级排名，会随其他同学成绩写入而变化，不要把它当作静态字段缓存。
 * 租户隔离依赖继承自 {@code BaseEntity} 的 {@code tenantId}。</p>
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