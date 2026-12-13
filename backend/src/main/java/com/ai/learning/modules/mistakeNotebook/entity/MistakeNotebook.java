package com.ai.learning.modules.mistakeNotebook.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 错题本，记录学生错题，用于后续练习
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_mistake_notebook")
@Schema(description = "错题本，记录学生错题，用于后续练习")
public class MistakeNotebook extends BaseEntity {


    /**
     * 错题记录ID
     */
    @Schema(description = "错题记录ID")
    private Long id;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private String studentCode;


    /**
     * 题目ID
     */
    @Schema(description = "题目ID")
    private Long questionId;


    /**
     * 来源考试活动ID
     */
    @Schema(description = "来源考试活动ID")
    private Long examActivityId;


    /**
     * 当时错误答案
     */
    @Schema(description = "当时错误答案")
    private String studentAnswer;


    /**
     * 错误原因
     */
    @Schema(description = "错误原因")
    private String errorReason;


    /**
     * 错误类型
     */
    @Schema(description = "错误类型")
    private Byte errorType;


    /**
     * 已订正次数
     */
    @Schema(description = "已订正次数")
    private Integer correctionCount;


    /**
     * 是否已掌握（0-未掌握，1-已掌握）
     */
    @Schema(description = "是否已掌握（0-未掌握，1-已掌握）")
    private Boolean mastered;


    /**
     * 添加时间
     */
    @Schema(description = "添加时间")
    private LocalDateTime addTime;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime updateTime;


}