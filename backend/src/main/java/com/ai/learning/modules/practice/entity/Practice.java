package com.ai.learning.modules.practice.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.time.LocalDateTime;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 用户练习表，存储用户上传的试卷和答题卡信息
 *
 * <p>核心载体：一次「上传试卷 → 识别切片 → 批改 → 出报告」的全流程都以本行记录的状态为准。
 * status 是唯一状态机入口（0 待处理 → 1 处理中 → 2 已完成 / 3 失败），任何环节都不得跳步写入，
 * 前端轮询与 WebSocket 推送都以 status 变化作为事件源。</p>
 *
 * <p>约束：写入与更新受租户拦截器约束（tenant_id 由框架追加），跨租户不可见；deleted 为逻辑删除，
 * 查询统一过滤 deleted = 1 的记录。与题目表按 exam_activity_id = practice.id 关联。</p>
 *
 * @author ph
 * @since 2026-05-19
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_practice")
@Schema(description = "用户练习表，存储用户上传的试卷和答题卡信息")
public class Practice extends BaseEntity {


    /**
     * 练习ID，主键
     */
    @Schema(description = "练习ID，主键")
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;


    /**
     * 上传用户ID（关联 t_user 表）
     */
    @Schema(description = "上传用户ID（关联 t_user 表）")
    private Long userId;

    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private String studentCode;

    /**
     * 练习标题，例如：高一数学期末模拟
     */
    @Schema(description = "练习标题，例如：高一数学期末模拟")
    private String title;


    /**
     * 学科代码，例如：math、chinese、english、physics、chemistry、biology
     */
    @Schema(description = "学科代码，例如：math、chinese、english、physics、chemistry、biology")
    private String subject;

    /**
     * 批改状态：0-待处理，1-处理中，2-已完成，3-失败
     */
    @Schema(description = "批改状态：0-待处理，1-处理中，2-已完成，3-失败")
    private Byte status;

    /**
     * 学生本次得分，批改完成后回填；未批改完成时为 null，展示层不能当作 0 分。
     */
    private java.math.BigDecimal studentScore;

    /**
     * 本卷总分，按识别出的题目分值累加，与 studentScore 同批次回填。
     */
    private java.math.BigDecimal totalScore;

    /**
     * 批改失败/跳过的页码，逗号分隔；用于前端提示「部分页未识别」并支持单页重试。
     */
    private String failedPages;

    /**
     * 失败原因摘要，写入 status = 3 时同步落库，供用户与运维定位（不放堆栈与密钥）。
     */
    private String errorMsg;

    /**
     * 已处理页数，批改过程中递增，与 totalPages 组成进度条；只在 status = 1 期间有意义。
     */
    private Integer processedPages;

    /**
     * 总页数，上传完成后即确定，用于计算进度与判断是否收齐。
     */
    private Integer totalPages;


    /**
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


    /**
     * 批改完成时间
     *
     *
     * 
     */
    @Schema(description = "批改完成时间")
    private LocalDateTime finishTime;


    /**
     * 逻辑删除：0-未删除，1-已删除
     */
    @Schema(description = "逻辑删除：0-未删除，1-已删除")
    private Boolean deleted;


}