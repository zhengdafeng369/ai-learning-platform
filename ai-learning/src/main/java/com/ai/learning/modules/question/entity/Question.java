package com.ai.learning.modules.question.entity;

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
 * 题目表，每个题目关联一个知识点（后续可扩展多知识点）
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_question")
@Schema(description = "题目表，每个题目关联一个知识点（后续可扩展多知识点）")
public class Question extends BaseEntity {


    /**
     * 题目ID
     */
    @Schema(description = "题目ID")
    private Long id;


    /**
     * 所属考试活动ID
     */
    @Schema(description = "所属考试活动ID")
    private Long examActivityId;


    /**
     * 题号，如 1, 2, 3
     */
    @Schema(description = "题号，如 1, 2, 3")
    private Integer questionNo;


    /**
     * 题目内容（OCR识别或手动输入）
     */
    @Schema(description = "题目内容（OCR识别或手动输入）")
    private String content;


    /**
     * 标准答案，如“A”或“y=x^2”
     */
    @Schema(description = "标准答案，如“A”或“y=x^2”")
    private String answer;

    @TableField("solution_steps")
    private String referenceSolutionJson;

    /**
     * 本题分值，如 5.00
     */
    @Schema(description = "本题分值，如 5.00")
    private BigDecimal score;


    /**
     * 题型：1-单选，2-多选，3-判断，4-填空，5-问答
     */
    @Schema(description = "题型：1-单选，2-多选，3-判断，4-填空，5-问答")
    private Byte type;


    /**
     * 题目截图路径（若OCR无法提取文本）
     */
    @Schema(description = "题目截图路径（若OCR无法提取文本）")
    private String imageUrl;

    private String cropPath;
    private String figurePaths;


    /**
     * 关联知识点ID，指向 knowledge_point 表
     */
    @Schema(description = "关联知识点ID，指向 knowledge_point 表")
    private Long knowledgePointId;


    /**
     * 难度等级：1-简单，2-中等，3-困难
     */
    @Schema(description = "难度等级：1-简单，2-中等，3-困难")
    private Byte difficulty;

    private Byte cognitiveComplexity;


    /**
     * 
     */
    @Schema(description = "")
    private Boolean deleted;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime updateTime;


}
