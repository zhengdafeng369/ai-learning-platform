package com.ai.learning.modules.examResult.vo;

  import com.ai.learning.modules.question.vo.QuestionVO;
  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;

  import java.math.BigDecimal;
  import java.time.LocalDateTime;
  import java.util.List;

  /**
   * 考试成绩汇总返回结构，部分接口会在其中附带题目明细。
   * <p>
   * {@code correctRate} 为 0–100 的百分比；排名随其他学生成绩变化，前端不要长期缓存。
   */
@Data
  @Schema(description = "考试成绩汇总，便于快速查询和排名VO")
  public class ExamResultVO {
    private String subject;
    private Boolean canManualGrade;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String gradingFailure;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private com.ai.learning.modules.practice.service.PracticeOperations.OnlineReference onlineReference;



      /**
       * 汇总ID
       */
      @Schema(description = "汇总ID")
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
       * 总分
       */
      @Schema(description = "总分")
      private BigDecimal totalScore;


      /**
       * 正确率（百分比），如 85.50
       */
      @Schema(description = "正确率（百分比），如 85.50")
      private BigDecimal correctRate;


      /**
       * 班级排名
       */
      @Schema(description = "班级排名")
      private Integer ranking;


      /**
       * 提交批改完成时间
       */
      @Schema(description = "提交批改完成时间")
      private LocalDateTime submitTime;


      private BigDecimal studentScore;
      private String studentCode;
      private String failedPages;
      private boolean manageable;
      private boolean rerunFailed;
      private List<QuestionVO> questions;
      private com.ai.learning.modules.practice.service.SimilarWrittenReview.Source similarSource;
      private Integer processedPages;
      private Integer totalPages;
      private Integer status;
  }