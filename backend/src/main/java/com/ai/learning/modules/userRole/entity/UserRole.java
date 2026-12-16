package com.ai.learning.modules.userRole.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 用户与角色（t_role）的多对多关联表 t_user_role。
 *
 * <p>注意：本表不继承 BaseEntity，既没有 tenant_id 也没有 deleted，
 * 因此租户隔离与软删除都需由调用方自行处理；删除账号时关联记录不会被数据库级联清理。
 * 这些关联只用于后台的角色分配展示，登录与功能权限判定只认 t_user.role + t_role_feature_permission。
 */
@Data
@TableName("t_user_role")
public class UserRole {
    private Long id;
    /** 用户 ID，对应 t_user.id */
    private Long userId;
    /** 角色 ID，对应 t_role.id */
    private Long roleId;
}