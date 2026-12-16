package com.ai.learning.modules.userRole.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.userRole.entity.UserRole;

/**
 * 用户-角色关联表的通用服务，只提供 MyBatis-Plus 的基类能力，没有额外业务规则。
 * 分配角色时请走 UserService（会校验角色存在并加锁），不要在这里裸插。
 *
 * @author ph
 * @since 2026-05-12
 */
public interface UserRoleService extends IService<UserRole> {

}