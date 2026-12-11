package com.ai.learning.modules.teacher.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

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