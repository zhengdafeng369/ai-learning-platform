package com.ai.learning.modules.question.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 题目表，每个题目关联一个知识点（后续可扩展多知识点）
 *
 * <p>边界说明：本表不存学生作答，得分与判定结果在练习相关表；也不存租户字段，
 * tenant_id 由框架的租户拦截器在 SQL 层追加，因此本实体的查询必须在租户上下文中执行。</p>
 *
 * <p>调用方：练习明细查询（QuestionMapper.selectForPractice）、批改与周报统计读取题干与分值。</p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_question")
@Schema(description = "题目表，每个题目关联一个知识点（后续可扩展多知识点）")
public class Question extends BaseEntity {


    /**
     * 题目ID
     */
    @Schema(description = "题目ID")
    private Long id;


    /**
     * 所属考试活动ID
     */
    @Schema(description = "所属考试活动ID")
    private Long examActivityId;


    /**
     * 题号，如 1, 2, 3
     */
    @Schema(description = "题号，如 1, 2, 3")
    private Integer questionNo;


    /**
     * 题目内容（OCR识别或手动输入）
     */
    @Schema(description = "题目内容（OCR识别或手动输入）")
    private String content;


    /**
     * 标准答案，如“A”或“y=x^2”
     */
    @Schema(description = "标准答案，如“A”或“y=x^2”")
    private String answer;

    /**
     * 参考解题步骤，对应列 solution_steps，以 JSON 数组字符串存储。
     * 批改与「相似题」生成会读取该字段作为讲解依据，格式必须保持 JSON 可解析，否则下游解析会失败。
     */
    @TableField("solution_steps")
    private String referenceSolutionJson;

    /**
     * 本题分值，如 5.00
     */
    @Schema(description = "本题分值，如 5.00")
    private BigDecimal score;


    /**
     * 题型：1-单选，2-多选，3-判断，4-填空，5-问答
     */
    @Schema(description = "题型：1-单选，2-多选，3-判断，4-填空，5-问答")
    private Byte type;


    /**
     * 题目截图路径（若OCR无法提取文本）
     */
    @Schema(description = "题目截图路径（若OCR无法提取文本）")
    private String imageUrl;

    /**
     * 题目切片图相对路径，由 ocr-service 输出到 outputs/crops，backend 只读取不生成。
     * 判题页与报告分享接口返回图片时依赖该路径，路径失效会导致前端图片 404。
     */
    private String cropPath;

    /**
     * 配图列表，多张图以分隔符拼接存储；用于题目含图表时的展示。
     */
    private String figurePaths;


    /**
     * 关联知识点ID，指向 knowledge_point 表
     */
    @Schema(description = "关联知识点ID，指向 knowledge_point 表")
    private Long knowledgePointId;


    /**
     * 难度等级：1-简单，2-中等，3-困难
     */
    @Schema(description = "难度等级：1-简单，2-中等，3-困难")
    private Byte difficulty;

    /**
     * 认知复杂度，取值口径由 ocr-service 识别结果给出，用于知识点掌握度与周报的难度分层统计。
     */
    private Byte cognitiveComplexity;


    /**
     * 软删除标记：查询一律带 deleted = 0，物理删除不在此表发生。
     */
    @Schema(description = "")
    private Boolean deleted;


    /**
     * 创建时间，由 MyBatis-Plus 自动填充，业务代码不要手工赋值。
     */
    @Schema(description = "")
    private LocalDateTime createTime;


    /**
     * 更新时间，由 MyBatis-Plus 自动填充，业务代码不要手工赋值。
     */
    @Schema(description = "")
    private LocalDateTime updateTime;


}
