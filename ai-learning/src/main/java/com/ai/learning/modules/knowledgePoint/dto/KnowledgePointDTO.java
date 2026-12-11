package com.ai.learning.modules.knowledgePoint.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
@Schema(description = "知识点表，支持树形结构DTO")
public class KnowledgePointDTO {
    private Long id;
    private String grade;
    private String curriculumSection;
    @NotBlank(message = "知识点名称不能为空")
    @Size(max = 100, message = "知识点名称最多100字")
    private String name;
    private Long parentId;
    private String subject;
    private Integer level;
    private Integer sortOrder;
    private String description;
    private Integer status;
}