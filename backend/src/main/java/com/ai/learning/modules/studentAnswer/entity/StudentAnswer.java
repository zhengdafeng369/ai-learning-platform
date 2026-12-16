package com.ai.learning.modules.studentAnswer.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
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
 * 学生每道题的答题明细，记录对错、得分和错误原因
 *
 * <p>一次练习（exam_activity_id）+ 一个学生（student_code）对应若干行，每行一题。
 * 注意 studentCode 是学生维度编码（字符串，对应学生编号/历史用户 ID 写法），不是 t_user 主键；
 * 与 DTO 里的 studentId(Long) 不是同一口径，写入前必须完成转换。
 * 继承 BaseEntity，带 tenant_id 与 deleted，跨表统计时需显式过滤。
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_student_answer")
@Schema(description = "学生每道题的答题明细，记录对错、得分和错误原因")
public class StudentAnswer extends BaseEntity {


    /**
     * 明细ID
     */
    @Schema(description = "明细ID")
    private Long id;


    /**
     * 考试活动ID
     */
    @Schema(description = "考试活动ID")
    private Long examActivityId;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private String studentCode;


    /**
     * 题目ID
     */
    @Schema(description = "题目ID")
    private Long questionId;


    /**
     * 学生答案（OCR识别文本）
     */
    @Schema(description = "学生答案（OCR识别文本）")
    private String studentAnswer;

    /** 批改状态标识，practice 模块使用的取值如 ungraded（未批改）、blank（未作答） */
    private String gradeStatus;
    /** 本题关联知识点（通常为逗号/分号分隔的知识点名称） */
    private String knowledgePoints;
    /** 解题步骤，供学生查看过程讲解 */
    private String solutionSteps;
    /** 批改评语/反馈 */
    private String feedback;


    /**
     * 是否正确：0-错误，1-正确
     */
    @Schema(description = "是否正确：0-错误，1-正确")
    private Boolean isCorrect;


    /**
     * 本题得分
     */
    @Schema(description = "本题得分")
    private BigDecimal obtainScore;


    /**
     * 错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”
     */
    @Schema(description = "错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”")
    private String errorReason;


    /**
     * 错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他
     */
    @Schema(description = "错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他")
    private Byte errorType;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


}