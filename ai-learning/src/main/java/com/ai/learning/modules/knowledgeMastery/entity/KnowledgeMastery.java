package com.ai.learning.modules.knowledgeMastery.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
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
 * 学生知识点掌握度，用于动态跟踪学习效果
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_knowledge_mastery")
@Schema(description = "学生知识点掌握度，用于动态跟踪学习效果")
public class KnowledgeMastery extends BaseEntity {


    /**
     * 记录ID
     */
    @Schema(description = "记录ID")
    private Long id;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private String studentCode;


    /**
     * 知识点ID
     */
    @Schema(description = "知识点ID")
    private Long knowledgePointId;


    /**
     * 掌握度（0-100），如 75.50
     */
    @Schema(description = "掌握度（0-100），如 75.50")
    private BigDecimal masteryLevel;


    /**
     * 累计涉及该知识点的题目数
     */
    @Schema(description = "累计涉及该知识点的题目数")
    private Integer totalQuestions;


    /**
     * 累计正确次数
     */
    @Schema(description = "累计正确次数")
    private Integer correctCount;


    /**
     * 最后一次涉及该知识点的考试时间
     */
    @Schema(description = "最后一次涉及该知识点的考试时间")
    private LocalDateTime lastExamTime;


    /**
     * 掌握度变化趋势：-1-下降，0-平稳，1-上升
     */
    @Schema(description = "掌握度变化趋势：-1-下降，0-平稳，1-上升")
    private Byte trend;


    /**
     * 最近更新时间
     */
    @Schema(description = "最近更新时间")
    private LocalDateTime updateTime;


}