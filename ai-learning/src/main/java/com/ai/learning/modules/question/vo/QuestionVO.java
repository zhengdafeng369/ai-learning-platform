package com.ai.learning.modules.question.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Schema(description = "题目表，每个题目关联一个知识点（后续可扩展多知识点）VO")
public class QuestionVO {
    private boolean recognitionAvailable;
    private int recognitionVersion = 1;
    private int recognitionAttempts;
    private boolean recognitionPending;
    private String recognitionOutcome;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String ocrDiagnostic;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private java.util.List<com.ai.learning.modules.practice.service.PracticeOperations.GradingIssue> gradingIssues;


    @Schema(description = "题目ID")
    private Long id;

    @Schema(description = "所属考试活动ID")
    private Long examActivityId;

    @Schema(description = "题号，如 1, 2, 3")
    private Integer questionNo;

    @Schema(description = "题目内容（OCR识别或手动输入）")
    private String content;

    private String originalDisplayContent;

    @Schema(description = "标准答案，如“A”或“y=x^2”")
    private String correctAnswer;   // 原 answer 字段，改名为 correctAnswer 更清晰，前端也匹配

    @Schema(description = "本题分值，如 5.00")
    private BigDecimal score;

    @Schema(description = "题型：1-单选，2-多选，3-判断，4-填空，5-问答")
    private Byte type;

    @Schema(description = "题型名称（展示用）")
    private String typeName;

    @Schema(description = "题目截图路径（若OCR无法提取文本）")
    private String imageUrl;

    private String questionId;
    private String cropQuestionId;
    private int figureCount;
    private String gradeStatus;
    private String feedback;
    private java.util.List<String> solutionSteps;
    private java.util.List<KnowledgeAssessment> knowledgePoints;

    public record KnowledgeAssessment(String name, String masteryLevel, String outcome) {}

    @Schema(description = "关联知识点ID，指向 knowledge_point 表")
    private Long knowledgePointId;

    @Schema(description = "知识点名称（展示用）")
    private String knowledgePoint;

    @Schema(description = "难度等级：1-简单，2-中等，3-困难")
    private Byte difficulty;

    private Byte cognitiveComplexity;

    @Schema(description = "难度名称（展示用）")
    private String difficultyName;

    // ========== 以下为新增字段（学生作答结果） ==========

    @Schema(description = "学生答案")
    private String studentAnswer;

    @Schema(description = "是否正确")
    private Boolean isCorrect;

    @Schema(description = "学生得分")
    private BigDecimal obtainScore;

    @Schema(description = "错误类型")
    private String errorType;

    @Schema(description = "错误原因")
    private String errorReason;

    // ========== 原有字段 ==========

    @Schema(description = "")
    private Boolean deleted;

    @Schema(description = "")
    private LocalDateTime createTime;

    @Schema(description = "")
    private LocalDateTime updateTime;
}
