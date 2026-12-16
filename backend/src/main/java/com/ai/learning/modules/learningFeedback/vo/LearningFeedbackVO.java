package com.ai.learning.modules.learningFeedback.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;

  /**
   * 学习反馈建议返回结构。
   * <p>
   * {@code feedbackType} 1 为知识点薄弱提醒、2 为错题练习推荐；{@code readStatus} 0 未读 / 1 已读。
   */
  @Data
  @Schema(description = "学习反馈建议VO")
  public class LearningFeedbackVO {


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