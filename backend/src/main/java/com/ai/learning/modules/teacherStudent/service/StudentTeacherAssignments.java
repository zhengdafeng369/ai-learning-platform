package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 学生与教师的直接绑定关系维护（t_teacher_student），仅管理员可操作。
 *
 * <p>只处理机构内的「通用」绑定（{@code subject_code = 'GENERAL'}、{@code class_code} 为空），
 * 班级维度的师生关系由班级成员表维护，不经本类。解除绑定是置 {@code bind_status = 0}
 * 并记录结束时间，保留历史以便追溯。</p>
 */
@Service
@RequiredArgsConstructor
public class StudentTeacherAssignments {
    private final JdbcTemplate db;
    private final StaffAccess access;

    /** 学生的任课教师条目，{@code directlyAssigned} 表示存在直接绑定（而非仅同班）。 */
    public record Teacher(String id, String name, boolean directlyAssigned) {}

    /**
     * 查询某学生当前的任课教师列表。
     *
     * <p>包含直接绑定与同班任教两种来源，{@code directlyAssigned} 用于前端区分。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 非管理员或学生不存在
     */
    public List<Teacher> list(Long studentId) {
        access.requireAdmin();
        Long tenant = access.account(studentId, "STUDENT").getTenantId();
        return db.query("""
                SELECT DISTINCT u.id, u.user_name,
                    EXISTS (SELECT 1 FROM t_teacher_student direct
                        WHERE direct.teacher_code = u.id AND direct.student_code = r.student_code
                        AND direct.org_code = u.tenant_id AND direct.subject_code = 'GENERAL'
                        AND direct.class_code IS NULL AND direct.bind_status = 1) AS directly_assigned
                FROM t_teacher_student r JOIN t_user u ON u.id = r.teacher_code
                WHERE r.student_code = ? AND u.tenant_id = ? AND u.role = 'TEACHER' AND u.deleted = 0
                    AND (r.org_code = u.tenant_id OR r.org_code IS NULL) AND r.bind_status = 1
                    AND (r.start_time IS NULL OR r.start_time <= NOW())
                    AND (r.end_time IS NULL OR r.end_time >= NOW())
                ORDER BY u.user_name, u.id
                """, (rs, n) -> new Teacher(rs.getString("id"), rs.getString("user_name"),
                rs.getBoolean("directly_assigned")), studentId, tenant);
    }

    /**
     * 建立学生与教师的直接绑定，已存在则复用原开始时间并解除结束时间。
     *
     * <p>依据唯一键做 upsert，因此重复调用幂等；教师与学生必须同机构且均处于启用状态。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 跨机构、账号禁用或非管理员
     */
    public void assign(Long studentId, Long teacherId) {
        access.requireAdmin();
        User student = access.account(studentId, "STUDENT");
        User teacher = access.account(teacherId, "TEACHER");
        Long tenant = access.targetTenant(student.getTenantId());
        if (!tenant.equals(teacher.getTenantId())) throw new BusinessException("教师与学生须属于同一机构");
        if (!Byte.valueOf((byte) 1).equals(student.getStatus())
                || !Byte.valueOf((byte) 1).equals(teacher.getStatus())) {
            throw new BusinessException("请选择已启用的教师和学生");
        }
        db.update("""
                INSERT INTO t_teacher_student
                    (teacher_code, student_code, org_code, subject_code, start_time, bind_status)
                VALUES (?, ?, ?, 'GENERAL', NOW(), 1)
                ON DUPLICATE KEY UPDATE
                    start_time = IF(bind_status = 1, start_time, NOW()), end_time = NULL, bind_status = 1
                """, teacherId, studentId, tenant);
    }

    /**
     * 解除直接绑定：置为失效并记录结束时间，不影响班级维度的师生关系。
     *
     * <p>只更新有效绑定，重复调用不会报错。</p>
     */
    public void unassign(Long studentId, Long teacherId) {
        access.requireAdmin();
        Long tenant = access.targetTenant(access.account(studentId, "STUDENT").getTenantId());
        access.account(teacherId, "TEACHER");
        db.update("""
                UPDATE t_teacher_student SET bind_status = 0, end_time = NOW()
                WHERE student_code = ? AND teacher_code = ? AND org_code = ?
                    AND subject_code = 'GENERAL' AND class_code IS NULL AND bind_status = 1
                """, studentId, teacherId, tenant);
    }
}
