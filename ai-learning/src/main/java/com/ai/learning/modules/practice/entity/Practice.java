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

    private java.math.BigDecimal studentScore;
    private java.math.BigDecimal totalScore;
    private String failedPages;
    private String errorMsg;
    private Integer processedPages;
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