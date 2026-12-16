package com.ai.learning.modules.knowledgePoint.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识点查询条件。
 * <p>
 * 年级条件必须经 {@code GradeCatalog.normalize} 归一后再拼进 SQL，否则历史数据的旧写法会漏查；
 * 分页参数沿用 {@code BaseQuery}。
 */
@Data
@Schema(description = "知识点表，支持树形结构查询对象")
public class KnowledgePointQuery extends BaseQuery {


    /**
     * 知识点ID
     */
    @Schema(description = "知识点ID")
    private Long id;

    private String grade;
    /**
     * 父知识点ID，用于树形结构，0表示顶级
     */
    @Schema(description = "父知识点ID，用于树形结构，0表示顶级")
    private Long parentId;


    /**
     * 知识点名称，如“二次函数”
     */
    @Schema(description = "知识点名称，如“二次函数”")
    private String name;


    /**
     * 所属科目，如“数学”
     */
    @Schema(description = "所属科目，如“数学”")
    private String subject;


    /**
     * 适用年级，如“高一”
     */
    @Schema(description = "适用年级，如“高一”")
    private String gradeLevel;


    /**
     * 知识点描述
     */
    @Schema(description = "知识点描述")
    private String description;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime updateTime;


}