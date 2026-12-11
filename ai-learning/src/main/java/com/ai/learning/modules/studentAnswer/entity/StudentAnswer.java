package com.ai.learning.modules.studentAnswer.entity;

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
 * 学生每道题的答题明细，记录对错、得分和错误原因
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_student_answer")
@Schema(description = "学生每道题的答题明细，记录对错、得分和错误原因")
public class StudentAnswer extends BaseEntity {


    /**
     * 明细ID
     */
    @Schema(description = "明细ID")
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
     * 题目ID
     */
    @Schema(description = "题目ID")
    private Long questionId;


    /**
     * 学生答案（OCR识别文本）
     */
    @Schema(description = "学生答案（OCR识别文本）")
    private String studentAnswer;

    private String gradeStatus;
    private String knowledgePoints;
    private String solutionSteps;
    private String feedback;


    /**
     * 是否正确：0-错误，1-正确
     */
    @Schema(description = "是否正确：0-错误，1-正确")
    private Boolean isCorrect;


    /**
     * 本题得分
     */
    @Schema(description = "本题得分")
    private BigDecimal obtainScore;


    /**
     * 错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”
     */
    @Schema(description = "错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”")
    private String errorReason;


    /**
     * 错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他
     */
    @Schema(description = "错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他")
    private Byte errorType;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


}