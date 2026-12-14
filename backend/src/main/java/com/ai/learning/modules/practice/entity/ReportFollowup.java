package com.ai.learning.modules.practice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 家长报告回执：家长对某份学情报告标记已读、写下家庭约定并回顾执行结果。
 * 同一学生、同一周期标识、同一学科只有一行，表内没有逻辑删除列。
 */
@Data
@TableName("t_report_followup")
@Schema(description = "家长报告回执")
public class ReportFollowup {

    @TableId(type = IdType.ASSIGN_ID)
    @Schema(description = "主键")
    private Long id;

    @Schema(description = "机构ID")
    private Long tenantId;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "周期标识，起始日|结束日|周期")
    private String periodKey;

    @Schema(description = "学科筛选，空串表示全科")
    private String subject;

    @Schema(description = "最近一次查看时间")
    private LocalDateTime viewedAt;

    @Schema(description = "最近一次查看的自然日")
    private LocalDate viewDate;

    @Schema(description = "累计查看天数")
    private Integer viewCount;

    @Schema(description = "家庭约定")
    private String actionText;

    @Schema(description = "约定时间")
    private LocalDateTime actionAt;

    @Schema(description = "回顾结果：done/partial/none")
    private String reviewResult;

    @Schema(description = "回顾说明")
    private String reviewText;

    @Schema(description = "回顾时间")
    private LocalDateTime reviewAt;

    @Schema(description = "来源地址摘要")
    private String ipHash;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
