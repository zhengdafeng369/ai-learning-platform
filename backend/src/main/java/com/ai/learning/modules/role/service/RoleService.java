package com.ai.learning.modules.role.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.role.entity.Role;

/**
 * 角色字典服务。除通用 CRUD 外只多一个「未被引用才删除」的安全删除。
 *
 * @author ph
 * @since 2026-05-12
 */
public interface RoleService extends IService<Role> {
    /**
     * 删除角色：先锁行，再检查是否被 t_user_role 或 t_user.role（按 roleCode）引用，
     * 未引用才逻辑删除。
     *
     * @return false 表示角色不存在（含已删除），删除本身是幂等语义
     * @throws com.ai.learning.framework.exception.BusinessException 角色仍被用户关联
     */
    boolean deleteUnused(Long id);

}