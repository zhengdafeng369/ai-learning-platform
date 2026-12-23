package com.ai.learning.modules.tenant.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.dto.*;
import com.ai.learning.modules.tenant.vo.TenantVO;
import com.ai.learning.modules.user.vo.UserVO;

import java.util.List;

/**
 * 机构（租户）主数据的读写，服务对象是平台超级管理员一侧的运营动作。
 *
 * <p>约定：所有写操作都会在同一个事务里同步机构管理员账号（新增时创建）与套餐容量快照；
 * 软删除只改 deleted 标记，不清理机构下的用户、学生与业务数据。
 * 本接口不负责会员余额、AI 请求额度扣减等运行时校验，那部分在 InstitutionCapacity 与 billing 模块。
 */
public interface TenantService {

    /** 分页查询 */
    PageResult<TenantVO> pageQuery(TenantQueryDTO query);

    /** 查询详情（含套餐信息和使用统计） */
    TenantVO getDetail(Long id);

    /** 检查编码是否可用 */
    boolean isCodeAvailable(String tenantCode, Long excludeId);

    /** 新增租户 */
    TenantVO create(TenantCreateDTO dto);

    /**
     * 按统一套餐批量开通机构及其管理员账号，整批同一事务，任一行失败整批回滚。
     *
     * @param packageId     本批共用的套餐/容量规格
     * @param institutions  机构明细，1~100 条，管理员手机号批内不可重复
     */
    void importInstitutions(Long packageId, java.util.List<TenantCreateDTO> institutions);

    /**
     * 入驻申请审批通过后开通机构：调用方已完成密码加密，这里不再校验明文密码规则。
     *
     * @param dto          机构资料
     * @param adminName    管理员姓名
     * @param passwordHash 已加密的管理员密码
     * @throws com.ai.learning.framework.exception.BusinessException 非平台超级管理员或入参为空时
     */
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
    /**
     * 设置机构学生端开关（B），仅平台超级管理员可调用，默认关闭。
     * 机构学生需同时开启学生端总开关（A）与学生开关（C）才能登录使用学生端。
     */
    TenantVO setStudentAccess(Long id, boolean enabled);
    /** 重置管理员密码 */
    void resetAdminPassword(Long tenantId, String newPassword);
}