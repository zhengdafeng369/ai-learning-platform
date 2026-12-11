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

@RestController
@RequestMapping("/api/role")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roleService;

    @PostMapping("/add")
    @Operation(summary = "新增角色")
    public Result<Boolean> add(@Validated @RequestBody RoleDTO dto) {
        Role entity = RoleConvert.INSTANCE.toEntity(dto);
        return Result.success(roleService.save(entity));
    }

    @PostMapping("/update")
    @Operation(summary = "修改角色")
    public Result<Boolean> update(@Validated @RequestBody RoleDTO dto) {
        Role entity = RoleConvert.INSTANCE.toEntity(dto);
        return Result.success(roleService.updateById(entity));
    }

    @PostMapping("/delete")
    @Operation(summary = "删除角色")
    public Result<Boolean> delete(@RequestParam Long id) {
        return Result.success(roleService.deleteUnused(id));
    }

    @GetMapping("/detail")
    @Operation(summary = "角色详情")
    public Result<RoleVO> detail(@RequestParam Long id) {
        Role role = roleService.getById(id);
        return Result.success(RoleConvert.INSTANCE.toVO(role));
    }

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