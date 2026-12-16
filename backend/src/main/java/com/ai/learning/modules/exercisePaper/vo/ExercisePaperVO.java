package com.ai.learning.modules.exercisePaper.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;

  import java.math.BigDecimal;
  import java.time.LocalDateTime;

  /**
   * 练习卷展示对象，字段与实体同名，供列表与详情直接渲染。
   *
   * <p>注意：studentId 在个人卷场景是学生 ID，在班级共用卷场景是班级 ID，前端需结合 basedOn/来源判断；
   * questions 仍是 JSON 字符串，需要前端自行解析。</p>
   */
  @Data
  @Schema(description = "系统生成的练习题或测试卷，可针对学生薄弱点自动出题VO")
  public class ExercisePaperVO {


      /**
       * 练习卷ID
       */
      @Schema(description = "练习卷ID")
      private Long id;


      /**
       * 学生ID（个人专属）或班级ID（班级共用）
       */
      @Schema(description = "学生ID（个人专属）或班级ID（班级共用）")
      private Long studentId;


      /**
       * 类型：1-日常练习，2-专项突破，3-模拟测试
       */
      @Schema(description = "类型：1-日常练习，2-专项突破，3-模拟测试")
      private Byte type;


      /**
       * 练习标题，如“二次函数专项练习”
       */
      @Schema(description = "练习标题，如“二次函数专项练习”")
      private String title;


      /**
       * 基于的数据来源，如“错误知识点：二次函数；难度中等”
       */
      @Schema(description = "基于的数据来源，如“错误知识点：二次函数；难度中等”")
      private String basedOn;


      /**
       * 题目ID列表，JSON格式：[1,2,3]
       */
      @Schema(description = "题目ID列表，JSON格式：[1,2,3]")
      private String questions;


      /**
       * 总分
       */
      @Schema(description = "总分")
      private BigDecimal totalScore;


      /**
       * 创建时间，由框架自动填充，仅用于展示与排序。
       */
      @Schema(description = "")
      private LocalDateTime createTime;


      /**
       * 状态：1-待完成，2-已完成
       */
      @Schema(description = "状态：1-待完成，2-已完成")
      private Byte status;


      /**
       * 完成时间
       */
      @Schema(description = "完成时间")
      private LocalDateTime completedTime;


      /**
       * 实际得分
       */
      @Schema(description = "实际得分")
      private BigDecimal score;


  }