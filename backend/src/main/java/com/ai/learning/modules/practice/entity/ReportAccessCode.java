package com.ai.learning.modules.practice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 家长报告访问码：家长输入 6 位码即可免登录查看学生报告，
 * 一个学生同时只保留一个有效码，重置时停用旧码。
 */
@Data
@TableName("t_report_access_code")
@Schema(description = "家长报告访问码")
public class ReportAccessCode {

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键")
    private Long id;

    @Schema(description = "访问码")
    private String code;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "机构ID")
    private Long tenantId;

    @Schema(description = "报告周期")
    private String period;

    @Schema(description = "学科筛选")
    private String subject;

    @Schema(description = "1有效 0停用")
    private Integer status;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
