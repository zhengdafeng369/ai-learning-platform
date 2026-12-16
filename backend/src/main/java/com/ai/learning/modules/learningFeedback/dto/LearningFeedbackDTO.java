package com.ai.learning.modules.learningFeedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学习反馈建议写入入参。
 * <p>
 * {@code studentId} 为学生用户 ID；{@code feedbackType} 只允许 1（知识点薄弱）或 2（错题推荐），
 * {@code readStatus} 由服务端控制，前端不需要传。
 */
@Data
@Schema(description = "学习反馈建议DTO")
public class LearningFeedbackDTO {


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