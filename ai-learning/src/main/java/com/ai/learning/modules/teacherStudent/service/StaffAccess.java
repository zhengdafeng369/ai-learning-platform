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

@Component
@RequiredArgsConstructor
public class StaffAccess {
    private final UserMapper users;
    private final JdbcTemplate db;
    private final TeacherStudentScope studentScope;

    public boolean isAdmin() {
        return switch (String.valueOf(TenantContext.getTenantName())) {
            case "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN", "SUPER_ADMIN" -> true;
            default -> false;
        };
    }

    public Long tenant() {
        Long tenant = TenantContext.getTenantId();
        if (tenant == null || tenant <= 0) throw new BusinessException("当前账号没有所属机构");
        return tenant;
    }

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

    public Long readTenant() {
        return TenantContext.isPlatformAdmin() ? null : tenant();
    }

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

    public List<Long> managedStudentIds() {
        return studentScope.readableStudents(teacherId(), tenant()).stream()
                .map(TeacherStudentScope.Student::id).toList();
    }

    public User account(Long id, String role) {
        if (id == null) throw new BusinessException("缺少账号 ID");
        User user = users.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getId, id).eq(User::getRole, role).eq(!TenantContext.isPlatformAdmin(), User::getTenantId, readTenant()));
        if (user == null) throw new BusinessException("账号不存在或不在当前机构");
        return user;
    }
}
