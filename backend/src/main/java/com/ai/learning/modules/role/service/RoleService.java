package com.ai.learning.modules.role.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.role.entity.Role;

/**
 *  Service
 *
 * @author ph
 * @since 2026-05-12
 */
public interface RoleService extends IService<Role> {
    boolean deleteUnused(Long id);

}