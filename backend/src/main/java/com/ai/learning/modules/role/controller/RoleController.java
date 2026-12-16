package com.ai.learning.modules.role.controller;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.PageUtils;
import com.ai.learning.modules.role.convert.RoleConvert;
import com.ai.learning.modules.role.dto.RoleDTO;
import com.ai.learning.modules.role.entity.Role;
import com.ai.learning.modules.role.query.QueryParam;
import com.ai.learning.modules.role.service.RoleService;
import com.ai.learning.modules.role.vo.RoleVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 角色字典（t_role）的维护接口，供后台给用户分配角色时挑选。
 *
 * <p>这里的角色只是「可分配的角色清单」，不承载实际权限：登录与功能权限判定用的是
 * t_user.role（ADMIN/TEACHER/STUDENT）与 t_role_feature_permission。
 * 接口本身未做平台管理员校验与租户隔离（t_role 无 tenant_id），属于共用字典。
 * 删除走 {@link com.ai.learning.modules.role.service.RoleService#deleteUnused}，
 * 已被用户引用的角色不允许删除。
 */
@RestController
@RequestMapping("/api/role")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roleService;

    /**
     * 新增角色：直接落库，未校验 roleCode 是否重复（重复值不会被数据库拦截，需由前端先查重）。
     */
    @PostMapping("/add")
    @Operation(summary = "新增角色")
    public Result<Boolean> add(@Validated @RequestBody RoleDTO dto) {
        Role entity = RoleConvert.INSTANCE.toEntity(dto);
        return Result.success(roleService.save(entity));
    }

    /**
     * 修改角色：按 id 更新非空字段，改 roleCode 不会同步修正已引用该编码的用户。
     */
    @PostMapping("/update")
    @Operation(summary = "修改角色")
    public Result<Boolean> update(@Validated @RequestBody RoleDTO dto) {
        Role entity = RoleConvert.INSTANCE.toEntity(dto);
        return Result.success(roleService.updateById(entity));
    }

    /**
     * 删除角色：仅当没有用户关联（t_user_role 或 t_user.role 引用）时才逻辑删除，
     * 否则抛「该角色仍关联用户，请先解除分配」。
     */
    @PostMapping("/delete")
    @Operation(summary = "删除角色")
    public Result<Boolean> delete(@RequestParam Long id) {
        return Result.success(roleService.deleteUnused(id));
    }

    /**
     * 角色详情：按 ID 取出角色字典记录。
     * <p>
     * 只读，不写库；角色不存在时返回成功结果但数据为 null。此处不做平台管理员校验与租户隔离（t_role 无 tenant_id）。
     *
     * @param id 角色 ID
     * @return 角色视图，不存在时为 null
     */
    @GetMapping("/detail")
    @Operation(summary = "角色详情")
    public Result<RoleVO> detail(@RequestParam Long id) {
        Role role = roleService.getById(id);
        return Result.success(RoleConvert.INSTANCE.toVO(role));
    }

    /**
     * 角色分页：名称模糊、编码与状态精确，按创建时间倒序；请求体可省略，省略时用默认分页。
     */
    @PostMapping("/page")
    @Operation(summary = "分页查询角色")
    public Result<PageResult<RoleVO>> page(@RequestBody(required = false) QueryParam param) {
        if (param == null) param = new QueryParam();
        LambdaQueryWrapper<Role> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(param.getRoleName())) {
            wrapper.like(Role::getRoleName, param.getRoleName());
        }
        if (StringUtils.hasText(param.getRoleCode())) {
            wrapper.eq(Role::getRoleCode, param.getRoleCode());
        }
        if (param.getStatus() != null) {
            wrapper.eq(Role::getStatus, param.getStatus());
        }
        wrapper.orderByDesc(Role::getCreateTime);

        PageResult<RoleVO> pageResult = PageUtils.queryPage(
                roleService.getBaseMapper(),
                param.getPageNum(),
                param.getPageSize(),
                wrapper,
                RoleConvert.INSTANCE::toVO
        );
        return Result.success(pageResult);
    }
}