package com.ai.learning.modules.studentAnswer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 答题明细的入参。注意这里的 studentId 是 Long，而实体存的是 studentCode(String)，
 * 转换时需自行完成映射，MapStruct 不会自动转换类型。
 */
@Data
@Schema(description = "学生每道题的答题明细，记录对错、得分和错误原因DTO")
public class StudentAnswerDTO {


    /**
     * 考试活动ID
     */
    @Schema(description = "考试活动ID")
    private Long examActivityId;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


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


}