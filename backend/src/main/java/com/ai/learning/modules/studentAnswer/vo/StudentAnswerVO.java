package com.ai.learning.modules.studentAnswer.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;

  import java.math.BigDecimal;
  import java.time.LocalDateTime;

  /**
   * 答题明细的响应对象；当前未被业务引用，字段口径与 DTO 的 studentId 不同（实体用 studentCode）。
   */
  @Data
  @Schema(description = "学生每道题的答题明细，记录对错、得分和错误原因VO")
  public class StudentAnswerVO {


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


      /**
       * 
       */
      @Schema(description = "")
      private LocalDateTime createTime;


  }