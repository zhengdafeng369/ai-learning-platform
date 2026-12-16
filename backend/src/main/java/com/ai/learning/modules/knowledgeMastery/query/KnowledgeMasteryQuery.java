package com.ai.learning.modules.knowledgeMastery.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 掌握度查询条件。
 * <p>
 * 只做筛选条件承载，本身不做权限校验：按学生查询时必须结合当前登录身份限定机构范围，
 * 否则会跨机构拿到他人掌握度。
 */
@Data
@Schema(description = "学生知识点掌握度，用于动态跟踪学习效果查询对象")
public class KnowledgeMasteryQuery extends BaseQuery {


    /**
     * 记录ID
     */
    @Schema(description = "记录ID")
    private Long id;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


    /**
     * 知识点ID
     */
    @Schema(description = "知识点ID")
    private Long knowledgePointId;


    /**
     * 掌握度（0-100），如 75.50
     */
    @Schema(description = "掌握度（0-100），如 75.50")
    private BigDecimal masteryLevel;


    /**
     * 累计涉及该知识点的题目数
     */
    @Schema(description = "累计涉及该知识点的题目数")
    private Integer totalQuestions;


    /**
     * 累计正确次数
     */
    @Schema(description = "累计正确次数")
    private Integer correctCount;


    /**
     * 最后一次涉及该知识点的考试时间
     */
    @Schema(description = "最后一次涉及该知识点的考试时间")
    private LocalDateTime lastExamTime;


    /**
     * 掌握度变化趋势：-1-下降，0-平稳，1-上升
     */
    @Schema(description = "掌握度变化趋势：-1-下降，0-平稳，1-上升")
    private Byte trend;


    /**
     * 最近更新时间
     */
    @Schema(description = "最近更新时间")
    private LocalDateTime updateTime;


}