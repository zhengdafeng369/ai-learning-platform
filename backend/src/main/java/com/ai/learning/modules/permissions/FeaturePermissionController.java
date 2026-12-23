package com.ai.learning.modules.permissions;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.billing.BillingService;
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
    private final StudentAccess studentAccess;
    private final BillingService billing;

    /** 学生端总开关（A）开关请求体。 */
    public record StudentAccessSwitch(Boolean enabled) {}

    /**
     * 查询学生端总开关（A）当前状态，默认关闭。
     * <p>
     * 仅平台超级管理员可调用；只读，不写库。
     *
     * @return true 表示总开关已开启；机构学生还需机构开关（B）与学生开关（C），独立学生还需学生开关（C）
     */
    @GetMapping("/api/saas/permissions/student-access")
    public Result<Boolean> studentAccess() {
        requirePlatform();
        return Result.success(studentAccess.globalEnabled());
    }

    /**
     * 开关学生端总开关（A），并记录操作人。
     * <p>
     * 仅平台超级管理员可调用。默认关闭；修改立即生效，关闭后学生登录、学生自助注册与已登录学生的业务请求都会被拒绝，
     * 教师与管理员不受影响。
     *
     * @param change 目标开关状态，null 视为未选择
     * @return 变更后的开关状态
     * @throws BusinessException 非超级管理员或未选择开关状态
     */
    @PutMapping("/api/saas/permissions/student-access")
    public Result<Boolean> updateStudentAccess(@RequestBody StudentAccessSwitch change) {
        requirePlatform();
        if (change.enabled() == null) throw new BusinessException("请选择学生端总开关状态");
        studentAccess.setGlobal(change.enabled(), billing.currentUser());
        return Result.success(studentAccess.globalEnabled());
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可配置功能权限");
    }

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
