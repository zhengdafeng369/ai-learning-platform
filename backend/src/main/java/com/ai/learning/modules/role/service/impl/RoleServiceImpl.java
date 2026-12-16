package com.ai.learning.modules.role.service.impl;

import com.ai.learning.modules.role.entity.Role;
import com.ai.learning.modules.role.mapper.RoleMapper;
import com.ai.learning.modules.role.service.RoleService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.RequiredArgsConstructor;
import com.ai.learning.framework.exception.BusinessException;

/**
 * <p>
 *  服务实现类：通用 CRUD 交给 MyBatis-Plus，额外提供带引用检查的安全删除。
 * </p>
 *
 * @author ph
 * @since 2026-05-12
 */
@Service
@RequiredArgsConstructor
public class RoleServiceImpl extends ServiceImpl<RoleMapper, Role> implements RoleService {
    private final JdbcTemplate jdbc;

    /**
     * 删除未被引用的角色：先对角色行加锁（防并发分配），再检查关联表与用户表引用，最后逻辑删除。
     *
     * @throws BusinessException 角色仍被用户关联
     */
    @Override
    @Transactional
    public boolean deleteUnused(Long id) {
        Role role = lambdaQuery().eq(Role::getId, id).last("FOR UPDATE").one();
        if (role == null) return false;
        boolean inUse = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM t_user_role WHERE role_id=?)
                    OR EXISTS (SELECT 1 FROM t_user WHERE role=? AND deleted=0)
                """, Boolean.class, id, role.getRoleCode()));
        if (inUse) throw new BusinessException("该角色仍关联用户，请先解除分配");
        return removeById(id);
    }

}
