package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账号权限与租户边界的统一入口，教师、班级、排课、薪资等模块共用。
 *
 * <p>所有跨模块的数据访问都应先经过这里，避免各模块自行判断角色导致越权：
 * 管理员判定看角色名，租户判定区分「当前上下文租户」与「本次操作目标租户」，
 * 平台管理员可跨机构但必须显式指定目标机构。</p>
 *
 * <p>方法均以抛出 {@code BusinessException} 的方式拒绝越权，不返回布尔值，
 * 便于调用方保持「校验即失败即中断」的写法。</p>
 */
@Component
@RequiredArgsConstructor
public class StaffAccess {
    private final UserMapper users;
    private final JdbcTemplate db;
    private final TeacherStudentScope studentScope;

    /** 当前账号是否为管理员（含平台超管与各类机构管理员）。 */
    public boolean isAdmin() {
        return switch (String.valueOf(TenantContext.getTenantName())) {
            case "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN", "SUPER_ADMIN" -> true;
            default -> false;
        };
    }

    /**
     * 当前登录账号所属机构，用于写入与查询的数据隔离。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 账号没有有效机构
     */
    public Long tenant() {
        Long tenant = TenantContext.getTenantId();
        if (tenant == null || tenant <= 0) throw new BusinessException("当前账号没有所属机构");
        return tenant;
    }

    /**
     * 解析本次操作真正作用的机构，写库前用它来决定 tenant_id。
     *
     * <p>非平台管理员只能操作自身机构，传入其他机构直接拒绝；平台管理员必须显式
     * 指定一个存在且未删除的机构。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 跨机构、未指定或机构不存在
     */
    public Long targetTenant(Long target) {
        if (!TenantContext.isPlatformAdmin()) {
            Long own = tenant();
            if (target != null && !own.equals(target)) throw new BusinessException("数据不属于当前机构");
            return own;
        }
        if (target == null || target <= 0 || db.queryForList(
                "SELECT id FROM t_tenant WHERE id=? AND deleted=0", Long.class, target).isEmpty()) {
            throw new BusinessException("请选择此操作对应的机构");
        }
        return target;
    }

    /**
     * 读取数据时使用的机构过滤条件。
     *
     * @return 平台管理员返回 null（不限制机构），其他账号返回自身机构
     */
    public Long readTenant() {
        return TenantContext.isPlatformAdmin() ? null : tenant();
    }

    /**
     * 要求当前账号具备管理员权限。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 非管理员或账号无机构
     */
    public void requireAdmin() {
        if (!TenantContext.isPlatformAdmin()) tenant();
        if (!isAdmin()) throw new BusinessException("仅机构管理员可管理账号");
    }

    private Long teacherId() {
        tenant();
        if (!"TEACHER".equals(TenantContext.getTenantName())) {
            throw new BusinessException("没有查看学生的权限");
        }
        Long id = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        User teacher = account(id, "TEACHER");
        if (!Byte.valueOf((byte) 1).equals(teacher.getStatus())) {
            throw new BusinessException("教师账号已禁用");
        }
        return id;
    }

    /**
     * 当前教师可见的学生 ID 列表，供学生列表与学情查询收窄数据范围。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 非教师身份或教师账号已禁用
     */
    public List<Long> managedStudentIds() {
        return studentScope.readableStudents(teacherId(), tenant()).stream()
                .map(TeacherStudentScope.Student::id).toList();
    }

    /**
     * 按 ID 与角色读取账号，并校验其属于当前可读机构。
     *
     * @param role 期望角色，如 TEACHER、STUDENT；角色不匹配同样视为不存在
     * @throws com.ai.learning.framework.exception.BusinessException ID 为空、账号不存在或跨机构
     */
    public User account(Long id, String role) {
        if (id == null) throw new BusinessException("缺少账号 ID");
        User user = users.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getId, id).eq(User::getRole, role).eq(!TenantContext.isPlatformAdmin(), User::getTenantId, readTenant()));
        if (user == null) throw new BusinessException("账号不存在或不在当前机构");
        return user;
    }
}
