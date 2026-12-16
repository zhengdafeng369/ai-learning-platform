package com.ai.learning.modules.permissions;

import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 功能权限接口：前端拉取当前用户的有效权限，平台侧维护各角色的功能开关。
 *
 * <p>/api/permissions/me 登录后即可访问（权限判定本身不受限制，否则会互相锁死）；
 * /api/saas/permissions/** 仅平台超级管理员可用，非管理员会在服务层抛业务异常。
 */
@RestController
@RequiredArgsConstructor
public class FeaturePermissionController {
    private final FeaturePermissions permissions;

    /**
     * 当前登录用户的有效权限，用于渲染菜单隐藏/只读与按钮开关。
     */
    @GetMapping("/api/permissions/me")
    public Result<FeaturePermissions.Effective> current() {
        return Result.success(permissions.current());
    }

    /**
     * 查看指定角色的功能点与当前权限（平台超级管理员）。
     */
    @GetMapping("/api/saas/permissions/{role}")
    public Result<List<FeaturePermissions.Item>> list(@PathVariable String role) {
        return Result.success(permissions.list(role));
    }

    /**
     * 修改指定角色的某个功能点权限（平台超级管理员），写入后对后续请求立即生效。
     */
    @PutMapping("/api/saas/permissions/{role}")
    public Result<Void> update(@PathVariable String role, @RequestBody FeaturePermissions.Update change) {
        permissions.update(role, change);
        return Result.success();
    }
}
