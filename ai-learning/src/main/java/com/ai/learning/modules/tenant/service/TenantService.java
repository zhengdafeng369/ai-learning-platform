package com.ai.learning.modules.tenant.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.dto.*;
import com.ai.learning.modules.tenant.vo.TenantVO;
import com.ai.learning.modules.user.vo.UserVO;

import java.util.List;

public interface TenantService {

    /** 分页查询 */
    PageResult<TenantVO> pageQuery(TenantQueryDTO query);

    /** 查询详情（含套餐信息和使用统计） */
    TenantVO getDetail(Long id);

    /** 检查编码是否可用 */
    boolean isCodeAvailable(String tenantCode, Long excludeId);

    /** 新增租户 */
    TenantVO create(TenantCreateDTO dto);

    void importInstitutions(Long packageId, java.util.List<TenantCreateDTO> institutions);

    TenantVO createReviewed(TenantCreateDTO dto, String adminName, String passwordHash);

    /** 编辑租户 */
    TenantVO update(TenantUpdateDTO dto);

    /** 删除租户（软删除） */
    void deleteTenant(Long id);

    /** 批量删除 */
    void batchDelete(List<Long> ids);

    /** 启用 */
    void enable(Long id);

    /** 禁用 */
    void disable(Long id);

    /** 续费 */
    TenantVO renew(RenewDTO dto);

    /** 升级套餐 */
    TenantVO upgradePackage(UpgradePackageDTO dto);
    /** 管理员信息查询 */
    UserVO getAdminByTenantId(Long tenantId);
    /** 重置管理员密码 */
    void resetAdminPassword(Long tenantId, String newPassword);
}