package com.ai.learning.modules.role.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.role.entity.Role;
import org.apache.ibatis.annotations.Mapper;

/**
 * 角色字典 Mapper，只有 BaseMapper 的通用能力。
 * 注意：角色被引用的检查用了手写 SQL，位于 RoleServiceImpl，不在此处。
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface RoleMapper extends BaseMapper<Role> {

}