package com.ai.learning.modules.practice.vo;

  import com.fasterxml.jackson.databind.annotation.JsonSerialize;
  import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;

  @Data
  @Schema(description = "用户练习表，存储用户上传的试卷和答题卡信息VO")
  public class PracticeVO {


      /**
       * 练习ID，主键
       */
      @Schema(description = "练习ID，主键")
      @JsonSerialize(using = ToStringSerializer.class)
      private Long id;

      private String studentCode;
      private String studentName;

      /**
       * 上传用户ID（关联 t_user 表）
       */
      @Schema(description = "上传用户ID（关联 t_user 表）")
      private Long userId;


      /**
       * 练习标题，例如：高一数学期末模拟
       */
      @Schema(description = "练习标题，例如：高一数学期末模拟")
      private String title;


      /**
       * 学科代码，例如：math、chinese、english、physics、chemistry、biology
       */
      @Schema(description = "学科代码，例如：math、chinese、english、physics、chemistry、biology")
      private String subject;


      /**
       * 试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg
       */
      @Schema(description = "试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg")
      private String paperFilePaths;


      /**
       * 答题卡图片路径，多张图片用分号（;）分隔
       */
      @Schema(description = "答题卡图片路径，多张图片用分号（;）分隔")
      private String answerFilePaths;


      /**
       * 批改状态：0-待处理，1-处理中，2-已完成，3-失败
       */
      @Schema(description = "批改状态：0-待处理，1-处理中，2-已完成，3-失败")
      private Byte status;

      private java.math.BigDecimal studentScore;
      private java.math.BigDecimal totalScore;
      private String errorMsg;
      private boolean manageable;
      private boolean similarWritten;
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      private com.ai.learning.modules.practice.service.PracticeOperations.OnlineReference onlineReference;


      /**
       * 创建时间
       */
      @Schema(description = "创建时间")
      private LocalDateTime createTime;


      /**
       * 批改完成时间
       */
      @Schema(description = "批改完成时间")
      private LocalDateTime finishTime;


      /**
       * 逻辑删除：0-未删除，1-已删除
       */
      @Schema(description = "逻辑删除：0-未删除，1-已删除")
      private Boolean deleted;


  }