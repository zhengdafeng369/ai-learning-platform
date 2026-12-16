package com.ai.learning.modules.userRole.service.impl;

import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.mapper.UserRoleMapper;
import com.ai.learning.modules.userRole.service.UserRoleService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 *  服务实现类：委托 MyBatis-Plus 的通用 CRUD，无自定义逻辑。
 *  关联的建立与重建由 UserServiceImpl 负责（先删后插），这里不提供事务包装。
 * </p>
 *
 * @author ph
 * @since 2026-05-12
 */
@Service
public class UserRoleServiceImpl extends ServiceImpl<UserRoleMapper, UserRole> implements UserRoleService {

}
