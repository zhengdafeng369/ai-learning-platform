package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class StudentTeacherAssignments {
    private final JdbcTemplate db;
    private final StaffAccess access;

    public record Teacher(String id, String name, boolean directlyAssigned) {}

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
