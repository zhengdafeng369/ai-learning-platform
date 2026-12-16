package com.ai.learning.modules.userRole.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.userRole.entity.UserRole;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户-角色关联表 Mapper，仅有 BaseMapper 的通用能力。
 * 按用户批量删除关联的写法见 UserController / UserServiceImpl（delete + eq(userId)）。
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface UserRoleMapper extends BaseMapper<UserRole> {

}