package com.ai.learning.modules.question.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 题目分页/条件查询入参，继承 BaseQuery 的分页与排序参数。
 *
 * <p>注意：这里的 examActivityId 在练习场景中实际存放的是练习 ID（题目与练习按 exam_activity_id 关联），
 * 复用该字段是为了不改表结构，传入练习之外的 ID 会查不到数据。查询同样受租户与软删除条件约束。</p>
 */
@Data
@Schema(description = "题目表，每个题目关联一个知识点（后续可扩展多知识点）查询对象")
public class QuestionQuery extends BaseQuery {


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