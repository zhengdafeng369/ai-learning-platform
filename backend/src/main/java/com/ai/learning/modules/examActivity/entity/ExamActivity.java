package com.ai.learning.modules.examActivity.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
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
 * 考试活动表，代表一次考试或一套试卷的元数据
 *
 * <p>状态机：{@code status} 0 未开始 → 1 进行中 → 2 批改中 → 3 已完成，业务统计只认 3；
 * {@code deleted} 为逻辑删除标记，删除后默认不可见；{@code tenantId} 是租户隔离依据，跨机构查询必须显式处理。
 * 周期性统计（周报、看板）按考试时间或完成时间的日期区间取数，注意两者可能只有一个有值。</p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_exam_activity")
@Schema(description = "考试活动表，代表一次考试或一套试卷的元数据")
public class ExamActivity extends BaseEntity {


    /**
     * 活动ID，主键
     */
    @Schema(description = "活动ID，主键")
    private Long id;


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


    /**
     * 逻辑删除：0-未删除，1-已删除
     */
    @Schema(description = "逻辑删除：0-未删除，1-已删除")
    private Boolean deleted;


    /**
     * 租户ID，多租户隔离
     */
    @Schema(description = "租户ID，多租户隔离")
    private Long tenantId;


    /**
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


    /**
     * 更新时间
     */
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;


}