package com.ai.learning.modules.classes.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("t_class_user")
public class ClassUser {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long classId;
    private Long userId;
    private String userType;
    private String roleType;
    private Integer status;
    private LocalDateTime joinTime;
    private LocalDateTime leaveTime;
    private Long tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}