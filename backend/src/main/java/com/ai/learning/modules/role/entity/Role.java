package com.ai.learning.modules.role.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 角色字典表 t_role 实体，仅描述「可分配的角色」及其编码，不含权限点。
 *
 * <p>与权限相关的两张表是分开的：t_user.role 决定数据归属与接口权限判定，
 * t_role_feature_permission 决定各功能点的读写开关。本表无 tenant_id，是全局共用字典；
 * deleted 为逻辑删除，status 用于停用（停用不影响已关联用户）。
 */
@Data
@TableName("t_role")
public class Role {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 角色展示名 */
    private String roleName;
    /** 角色编码，删除前会用它检查 t_user.role 是否仍在引用 */
    private String roleCode;
    /** 状态：是否启用（1 启用、0 停用） */
    private Byte status;
    /** 备注 */
    private String remark;
    @TableLogic
    private Boolean deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Long createBy;
    private Long updateBy;
}