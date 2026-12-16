package com.ai.learning.modules.knowledgePoint.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 知识点表，支持树形结构
 *
 * <p>字段约定：{@code grade} 只能保存 12 个「学段+年级」组合值，读写都要经 {@code GradeCatalog} 归一；
 * {@code code} 由服务端生成后不再变化，是外部引用的稳定标识；{@code parentId} 为 0 表示根节点；
 * {@code deleted} 为逻辑删除标记，删除后查询默认不可见；{@code tenantId} 为空表示平台共享知识点。</p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@TableName("t_knowledge_point")
@Schema(description = "知识点表，支持树形结构")
public class KnowledgePoint {
    @TableId(type = IdType.AUTO)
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
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Boolean deleted;
    private Long tenantId;
}