package com.ai.learning.modules.userRole.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("t_user_role")
public class UserRole {
    private Long id;
    private Long userId;
    private Long roleId;
}