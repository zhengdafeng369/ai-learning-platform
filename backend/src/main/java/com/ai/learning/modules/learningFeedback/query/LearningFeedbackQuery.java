package com.ai.learning.modules.learningFeedback.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "学习反馈建议查询对象")
public class LearningFeedbackQuery extends BaseQuery {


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