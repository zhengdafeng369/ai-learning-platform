package com.ai.learning.modules.knowledgePoint.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;
  import java.util.List;

/**
 * 知识点返回结构，树形接口会在 {@code children} 上挂载子节点。
 * <p>
 * {@code grade} 一定是 GradeCatalog 的组合值（如「初中二年级」），前端直接展示即可，与题库写法（七年级）不同；
 * {@code code} 是稳定引用标识，改名不会变。
 */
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