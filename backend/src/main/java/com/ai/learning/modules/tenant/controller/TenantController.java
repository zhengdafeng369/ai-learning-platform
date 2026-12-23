package com.ai.learning.modules.tenant.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.tenant.dto.*;
import com.ai.learning.modules.tenant.service.TenantService;
import com.ai.learning.modules.tenant.vo.TenantVO;
import com.ai.learning.modules.user.vo.UserVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import javax.validation.constraints.NotEmpty;
import java.util.List;

/**
 * SaaS管理端 - 租户（机构）管理
 *
 * <p>仅平台超级管理员使用。本控制器管理的是「机构」这一层数据：开通机构时会连同机构管理员账号
 * 一起创建（角色 ADMIN），并把所选套餐的容量（学生/教师名额、AI 调用额度、存储上限）拷贝到租户记录；
 * 删除为逻辑删除（deleted 标记），不会清理该机构下的用户与业务数据。
 * 机构侧自助查看/修改自己的资料请走 InstitutionProfileController，不要复用这里的接口。
 *
 * @author system
 * @since 2026-06-15
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/saas/tenant")
@Tag(name = "SaaS管理端 - 机构管理")
@Validated
public class TenantController extends BaseController {

    private final TenantService tenantService;

    // ==================== 查询 ====================

    /**
     * 分页查询租户列表
     */
    @GetMapping("/page")
    @Operation(summary = "分页查询租户列表")
    public Result<PageResult<TenantVO>> page(@Valid TenantQueryDTO query) {
        PageResult<TenantVO> pageResult = tenantService.pageQuery(query);
        return success(pageResult);
    }
    /**
     * 获取机构的管理员信息
     */
    @GetMapping("/{id}/admin")
    @Operation(summary = "获取机构管理员信息")
    public Result<UserVO> getAdmin(@PathVariable Long id) {
        return success(tenantService.getAdminByTenantId(id));
    }
    /**
     * 重置机构管理员密码
     */
    @PutMapping("/{id}/reset-admin-password")
    @Operation(summary = "重置机构管理员密码")
    public Result<Void> resetAdminPassword(@PathVariable Long id, @RequestParam(required = false) String newPassword) {
        tenantService.resetAdminPassword(id, newPassword);
        return success();
    }
    /**
     * 查询租户详情
     */
    @GetMapping("/{id}")
    @Operation(summary = "查询租户详情")
    public Result<TenantVO> detail(
            @Parameter(description = "租户ID", required = true)
            @PathVariable Long id) {
        TenantVO vo = tenantService.getDetail(id);
        return success(vo);
    }

    /** 机构学生端开关（B）请求体。 */
    public record StudentAccessSwitch(Boolean enabled) {}

    /**
     * 设置机构学生端开关（B）：仅平台超级管理员可用，默认关闭。
     * 机构学生需同时开启学生端总开关（A）与本人学生开关（C）才能登录使用学生端。
     */
    @PutMapping("/{id}/student-access")
    @Operation(summary = "设置机构学生端开关")
    public Result<TenantVO> studentAccess(
            @Parameter(description = "租户ID", required = true) @PathVariable Long id,
            @RequestBody StudentAccessSwitch change) {
        if (change.enabled() == null) {
            throw new com.ai.learning.framework.exception.BusinessException("请选择机构学生端开关状态");
        }
        return success(tenantService.setStudentAccess(id, change.enabled()));
    }

    /**
     * 检查租户编码是否可用
     */
    @GetMapping("/check-code")
    @Operation(summary = "检查租户编码是否可用")
    public Result<Boolean> checkCode(
            @Parameter(description = "租户编码") @RequestParam String tenantCode,
            @Parameter(description = "排除的租户ID（编辑时传入）") @RequestParam(required = false) Long excludeId) {
        boolean available = tenantService.isCodeAvailable(tenantCode, excludeId);
        return success(available);
    }

    // ==================== 新增 ====================

    /**
     * 新增租户（注册机构）
     */
    @PostMapping
    @Operation(summary = "新增租户")
    public Result<TenantVO> create(@Valid @RequestBody TenantCreateDTO dto) {
        TenantVO vo = tenantService.create(dto);
        return success(vo);
    }

    /**
     * 批量开通机构的请求体：整批共用同一个套餐（容量规格），行内若显式带了不一致的 packageId 会被拒绝。
     */
    public record InstitutionImport(Long packageId, java.util.List<TenantCreateDTO> institutions) {}

    /**
     * 批量新增机构及其管理员账号。
     *
     * <p>整批在同一个事务内执行，任意一行失败（手机号重复、编码或账号已存在、字段校验不通过）
     * 都会回滚整批，异常信息会带上是 Excel 的第几行（表头占第 1 行）。单批上限 100 家。
     *
     * @param command 统一套餐与机构明细列表
     */
    @PostMapping("/import")
    @Operation(summary = "批量新增机构及管理员")
    public Result<Void> importInstitutions(@RequestBody InstitutionImport command) {
        tenantService.importInstitutions(command.packageId(), command.institutions());
        return success();
    }

    // ==================== 修改 ====================

    /**
     * 编辑租户信息
     */
    @PutMapping("/{id}")
    @Operation(summary = "编辑租户信息")
    public Result<TenantVO> update(
            @Parameter(description = "租户ID", required = true) @PathVariable Long id,
            @Valid @RequestBody TenantUpdateDTO dto) {
        dto.setId(id);
        TenantVO vo = tenantService.update(dto);
        return success(vo);
    }

    // ==================== 删除 ====================

    /**
     * 删除单个租户
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除租户")
    public Result<Void> delete(
            @Parameter(description = "租户ID", required = true)
            @PathVariable Long id) {
        tenantService.deleteTenant(id);
        return success();
    }

    /**
     * 批量删除租户
     */
    @DeleteMapping("/batch")
    @Operation(summary = "批量删除租户")
    public Result<Void> batchDelete(
            @Parameter(description = "租户ID列表", required = true)
            @RequestBody @NotEmpty(message = "ID列表不能为空") List<Long> ids) {
        tenantService.batchDelete(ids);
        return success();
    }

    // ==================== 状态操作 ====================

    /**
     * 启用租户
     */
    @PutMapping("/{id}/enable")
    @Operation(summary = "启用租户")
    public Result<Void> enable(
            @Parameter(description = "租户ID", required = true)
            @PathVariable Long id) {
        tenantService.enable(id);
        return success();
    }

    /**
     * 禁用租户
     */
    @PutMapping("/{id}/disable")
    @Operation(summary = "禁用租户")
    public Result<Void> disable(
            @Parameter(description = "租户ID", required = true)
            @PathVariable Long id) {
        tenantService.disable(id);
        return success();
    }

    /**
     * 续费（延长到期时间）
     */
    @PutMapping("/{id}/renew")
    @Operation(summary = "续费")
    public Result<TenantVO> renew(
            @Parameter(description = "租户ID", required = true) @PathVariable Long id,
            @Valid @RequestBody RenewDTO dto) {
        dto.setTenantId(id);
        TenantVO vo = tenantService.renew(dto);
        return success(vo);
    }

    /**
     * 升级套餐
     */
    @PutMapping("/{id}/upgrade-package")
    @Operation(summary = "升级套餐")
    public Result<TenantVO> upgradePackage(
            @Parameter(description = "租户ID", required = true) @PathVariable Long id,
            @Valid @RequestBody UpgradePackageDTO dto) {
        dto.setTenantId(id);
        TenantVO vo = tenantService.upgradePackage(dto);
        return success(vo);
    }
}