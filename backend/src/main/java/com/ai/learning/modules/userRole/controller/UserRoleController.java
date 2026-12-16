package com.ai.learning.modules.userRole.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.userRole.service.UserRoleService;
import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.dto.UserRoleDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 用户-角色关联的脚手架接口（代码生成后未落地）。
 *
 * <p>现状：add / update 未实现，只返回成功；detail / delete 直接按主键操作关联表。
 * 没有权限校验，也没有租户隔离（t_user_role 不带 tenant_id），因此不要从这里改角色——
 * 实际的角色分配与清理在 UserServiceImpl 的 saveWithRoles / updateWithRoles 中完成。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/userRole")
@Tag(name = "")
public class UserRoleController extends BaseController {

    private final UserRoleService  userRoleService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody UserRoleDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody UserRoleDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<UserRole> detail(Long id){

        return success(
                userRoleService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        userRoleService.removeById(id);

        return success();
    }

}