package com.ai.learning.modules.teacher.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 教师档案实体，对应 t_teacher_info，与账号表 t_user 按 {@code userId} 一对一。
 *
 * <p>存放教学与薪酬属性：{@code subject} 学科、{@code baseSalary} 底薪（参与薪资结算）、
 * {@code hourlyRate} 默认课时费率；{@code studentCount}/{@code courseCount} 为冗余统计，
 * 实际展示值由查询实时聚合，不要把它们当作权威数据。</p>
 */
@Data
@TableName("t_teacher_info")
public class TeacherInfo {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String subject;
    private Integer baseSalary;
    private Integer hourlyRate;
    private Integer studentCount;
    private Integer courseCount;
    private LocalDateTime joinTime;
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}