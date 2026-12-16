package com.ai.learning.modules.knowledgeMastery.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 掌握度写入入参。
 * <p>
 * {@code studentId} 是学生用户 ID，落库时会转成学生编码，与服务端存储字段不同名；
 * {@code masteryLevel} 需落在 0–100，{@code trend} 只能是 -1/0/1。
 */
@Data
@Schema(description = "学生知识点掌握度，用于动态跟踪学习效果DTO")
public class KnowledgeMasteryDTO {


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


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


}