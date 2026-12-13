package com.ai.learning.modules.knowledgePoint.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;
  import java.util.List;

@Data
  @Schema(description = "知识点表，支持树形结构VO")
  public class KnowledgePointVO {
      private Long id;
      private String grade;
      private String curriculumSection;
      private String name;
      private String code;
      private Long parentId;
      private String subject;
      private Integer level;
      private Integer sortOrder;
      private String description;
      private Integer status;
      private LocalDateTime createTime;
      private LocalDateTime updateTime;
      private List<KnowledgePointVO> children; // 用于树形结构
  }