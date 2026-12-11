package com.ai.learning.modules.learningFeedback.entity;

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
 * 学习反馈建议
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_learning_feedback")
@Schema(description = "学习反馈建议")
public class LearningFeedback extends BaseEntity {


    /**
     * 
     */
    @Schema(description = "")
    private Long id;


    /**
     * 
     */
    @Schema(description = "")
    private Long studentId;


    /**
     * 反馈类型：1-知识点薄弱提醒，2-错题练习推荐
     */
    @Schema(description = "反馈类型：1-知识点薄弱提醒，2-错题练习推荐")
    private Byte feedbackType;


    /**
     * 反馈内容，如“您在二次函数上掌握度较低，建议练习相关题目”
     */
    @Schema(description = "反馈内容，如“您在二次函数上掌握度较低，建议练习相关题目”")
    private String content;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime generatedTime;


    /**
     * 是否已读
     */
    @Schema(description = "是否已读")
    private Byte readStatus;


}