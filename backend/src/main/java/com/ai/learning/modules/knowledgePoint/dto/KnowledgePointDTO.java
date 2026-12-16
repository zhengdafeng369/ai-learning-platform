package com.ai.learning.modules.knowledgePoint.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 知识点新增/编辑入参。
 * <p>
 * 注意 {@code code}、{@code deleted}、{@code tenantId} 不在入参中：编码由服务端生成，机构归属由父节点或当前上下文决定，
 * 前端传了也不会生效。{@code grade} 允许传题库写法（一年级/七年级/高一），服务端会统一归一为组合值。
 */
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