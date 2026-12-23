package com.ai.learning.modules.permissions;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 学生端可用开关（表 t_student_access_rule，按 scope_type + scope_id 存储，无记录一律视为关闭）：
 * A 全局总开关（GLOBAL，scope_id=1）、B 机构批量开关（TENANT，scope_id=机构ID）、C 学生开关（STUDENT，scope_id=学生账号ID）。
 *
 * <p>判定规则收敛为 {@code A && C}：B 不是登录的必须条件，只是机构级批量操作 C 的入口——
 * 开启 B 会把该机构所有学生的 C 置为开启，关闭 B 会把它们的 C 全部关闭；B 未开启时仍可单独开启某个学生的 C。
 * 开启 B 或 C 都要求 A 已开启；A 关闭后所有学生立即失效（数据保留，重新开启 A 后按各自 C 生效）。
 * 教师、机构管理员与超级管理员不受影响。读取不加缓存，修改立即生效。</p>
 */
@Service
@RequiredArgsConstructor
public class StudentAccess {
    private static final String GLOBAL = "GLOBAL";
    private static final String TENANT = "TENANT";
    private static final String STUDENT = "STUDENT";
    private static final long GLOBAL_ID = 1L;
    private static final String GLOBAL_REQUIRED = "请先开启学生端总开关";
    private final JdbcTemplate db;

    /** A：学生端总开关，默认关闭。 */
    public boolean globalEnabled() {
        return enabled(GLOBAL, GLOBAL_ID);
    }

    /** B：机构批量开关当前状态，默认关闭（仅用于机构列表展示）。 */
    public boolean tenantEnabled(Long tenantId) {
        return tenantId != null && enabled(TENANT, tenantId);
    }

    /** C：单个学生是否允许登录学生端，默认关闭。 */
    public boolean studentEnabled(Long userId) {
        return userId != null && enabled(STUDENT, userId);
    }

    /**
     * 判断账号是否允许使用学生端：非学生角色一律放行；学生需总开关 A 与本人开关 C 同时开启。
     */
    public boolean allowed(Long userId, String role, Long tenantId) {
        if (!"STUDENT".equals(role)) return true;
        return globalEnabled() && studentEnabled(userId);
    }

    /**
     * 断言账号允许使用学生端，不满足时抛业务异常，供登录与过滤器快速失败。
     *
     * @throws BusinessException 学生端未开放
     */
    public void requireAllowed(Long userId, String role, Long tenantId) {
        if (!allowed(userId, role, tenantId)) throw new BusinessException("学生端暂未开放使用");
    }

    /**
     * 断言学生端总开关已开启（学生自助注册入口使用）。
     *
     * @throws BusinessException 学生端未开放
     */
    public void requireGlobalEnabled() {
        if (!globalEnabled()) throw new BusinessException("学生端暂未开放使用");
    }

    /**
     * 开关总开关 A：关闭时把全部机构开关 B 与学生开关 C 复位为关闭，
     * 保证「A 关闭后所有学生权限都被关闭」在数据与界面上一致；重新开启 A 后需重新配置 B/C。
     */
    @org.springframework.transaction.annotation.Transactional
    public void setGlobal(boolean enabled, Long operator) {
        save(GLOBAL, GLOBAL_ID, enabled, operator);
        if (!enabled) {
            db.update("""
                    UPDATE t_student_access_rule SET enabled=0, updated_by=?, updated_at=CURRENT_TIMESTAMP
                    WHERE scope_type IN ('TENANT','STUDENT') AND enabled=1
                    """, operator);
        }
    }

    /**
     * 开关机构 B：开启时批量打开该机构所有学生的 C，关闭时批量关闭；
     * 开启要求 A 已开启，关闭不受限。
     *
     * @throws BusinessException A 未开启时尝试开启 B
     */
    public void setTenant(Long tenantId, boolean enabled, Long operator) {
        if (enabled && !globalEnabled()) throw new BusinessException(GLOBAL_REQUIRED);
        save(TENANT, tenantId, enabled, operator);
        // 独立学生 tenant_id 用自身 ID 占位，按 user_type 排除，避免与机构 ID 数值相同被误伤
        db.update("""
                INSERT INTO t_student_access_rule (scope_type, scope_id, enabled, updated_by)
                SELECT 'STUDENT', id, ?, ?
                FROM t_user
                WHERE role='STUDENT' AND tenant_id=? AND deleted=0
                  AND (user_type IS NULL OR user_type <> 'INDEPENDENT_STUDENT')
                ON DUPLICATE KEY UPDATE enabled=VALUES(enabled), updated_by=VALUES(updated_by), updated_at=CURRENT_TIMESTAMP
                """, enabled, operator, tenantId);
    }

    /**
     * 开关单个学生 C：开启要求 A 已开启，关闭不受限（即使 B 未开启也可单独开启 C）。
     *
     * @throws BusinessException A 未开启时尝试开启 C
     */
    public void setStudent(Long userId, boolean enabled, Long operator) {
        if (enabled && !globalEnabled()) throw new BusinessException(GLOBAL_REQUIRED);
        save(STUDENT, userId, enabled, operator);
    }

    /**
     * 新加入机构的学生继承机构开关 B：B 已开启时把该学生的 C 默认打开，B 关闭时保持默认关闭。
     * 仅用于机构学生（独立学生没有机构，不调用）。
     */
    public void applyDefaultForNewStudent(Long userId, Long tenantId) {
        if (tenantEnabled(tenantId)) save(STUDENT, userId, true, null);
    }

    private boolean enabled(String scope, Long scopeId) {
        List<Boolean> found = db.query("SELECT enabled FROM t_student_access_rule WHERE scope_type=? AND scope_id=?",
                (rs, n) -> rs.getBoolean(1), scope, scopeId);
        return !found.isEmpty() && Boolean.TRUE.equals(found.get(0));
    }

    private void save(String scope, Long scopeId, boolean enabled, Long operator) {
        db.update("""
                INSERT INTO t_student_access_rule (scope_type, scope_id, enabled, updated_by) VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE enabled=VALUES(enabled), updated_by=VALUES(updated_by), updated_at=CURRENT_TIMESTAMP
                """, scope, scopeId, enabled, operator);
    }
}
