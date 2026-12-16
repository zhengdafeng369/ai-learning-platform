package com.ai.learning.modules.exercisePaper.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 练习卷新增/编辑入参。
 *
 * <p>不含 id、租户、时间戳与 deleted，这些由服务端写入；score 与 completedTime 属于作答后回填字段，
 * 由批改链路更新，前端不应在创建时提交。</p>
 */
@Data
@Schema(description = "系统生成的练习题或测试卷，可针对学生薄弱点自动出题DTO")
public class ExercisePaperDTO {


    /**
     * 学生ID（个人专属）或班级ID（班级共用）
     */
    @Schema(description = "学生ID（个人专属）或班级ID（班级共用）")
    private Long studentId;


    /**
     * 类型：1-日常练习，2-专项突破，3-模拟测试
     */
    @Schema(description = "类型：1-日常练习，2-专项突破，3-模拟测试")
    private Byte type;


    /**
     * 练习标题，如“二次函数专项练习”
     */
    @Schema(description = "练习标题，如“二次函数专项练习”")
    private String title;


    /**
     * 基于的数据来源，如“错误知识点：二次函数；难度中等”
     */
    @Schema(description = "基于的数据来源，如“错误知识点：二次函数；难度中等”")
    private String basedOn;


    /**
     * 题目ID列表，JSON格式：[1,2,3]
     */
    @Schema(description = "题目ID列表，JSON格式：[1,2,3]")
    private String questions;


    /**
     * 总分
     */
    @Schema(description = "总分")
    private BigDecimal totalScore;


    /**
     * 状态：1-待完成，2-已完成
     */
    @Schema(description = "状态：1-待完成，2-已完成")
    private Byte status;


    /**
     * 完成时间
     */
    @Schema(description = "完成时间")
    private LocalDateTime completedTime;


    /**
     * 实际得分
     */
    @Schema(description = "实际得分")
    private BigDecimal score;


}