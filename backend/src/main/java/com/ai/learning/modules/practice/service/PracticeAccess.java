package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.teacherStudent.service.TeacherStudentScope;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

@Component
@RequiredArgsConstructor
public class PracticeAccess {
    private final JdbcTemplate db;
    private final TeacherStudentScope studentScope;

    public record Account(Long user, Long tenant, String role) {
        public boolean platform() { return "SUPER_ADMIN".equals(role); }
        public boolean institutionAdmin() {
            return "ADMIN".equals(role) || "TENANT_ADMIN".equals(role) || "INSTITUTION_ADMIN".equals(role);
        }
    }
    public record Student(String id, String name) {}

    public Account current() {
        return new Account((Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal(),
                TenantContext.getTenantId(), TenantContext.getTenantName());
    }

    public List<Student> managedStudents(Account account) {
        if ("TEACHER".equals(account.role())) {
            return studentScope.readableStudents(account.user(), account.tenant()).stream()
                    .map(student -> new Student(student.id().toString(), student.name())).toList();
        }
        return directlyManagedStudents(account);
    }

    public List<Student> directlyManagedStudents(Account account) {
        if (account.platform()) {
            return db.query("SELECT id, user_name FROM t_user WHERE role = 'STUDENT' AND deleted = 0 ORDER BY user_name, id",
                    (rs, n) -> new Student(rs.getString("id"), rs.getString("user_name")));
        }
        if (account.tenant() == null) return List.of();
        String sql = """
                SELECT id, user_name FROM t_user u
                WHERE u.tenant_id = ? AND u.role = 'STUDENT' AND u.deleted = 0
                """;
        if (account.institutionAdmin()) {
            return db.query(sql + " ORDER BY user_name, id", (rs, n) ->
                    new Student(rs.getString("id"), rs.getString("user_name")), account.tenant());
        }
        if ("TEACHER".equals(account.role())) {
            return db.query(sql + """
                    AND EXISTS (SELECT 1 FROM t_teacher_student r WHERE r.teacher_code = ?
                        AND r.student_code = u.id AND r.bind_status = 1
                        AND (r.org_code IS NULL OR r.org_code = u.tenant_id)
                        AND (r.start_time IS NULL OR r.start_time <= NOW())
                        AND (r.end_time IS NULL OR r.end_time >= NOW()))
                    ORDER BY user_name, id
                    """, (rs, n) -> new Student(rs.getString("id"), rs.getString("user_name")),
                    account.tenant(), account.user());
        }
        return List.of();
    }

    public List<String> recordStudentCodes(Account account, Long requested) {
        if (requested != null) return List.of(requested.toString());
        var codes = new java.util.ArrayList<String>();
        codes.add(account.user().toString());
        if ("TEACHER".equals(account.role())) managedStudents(account).forEach(student -> codes.add(student.id()));
        return codes;
    }

    public boolean canReadStudent(Account account, Long studentId) {
        return account.platform() || account.user().equals(studentId) || managedStudents(account).stream()
                .anyMatch(student -> student.id().equals(studentId.toString()));
    }

    public java.util.Map<Long, String> studentNames(List<Practice> records) {
        if (records.isEmpty()) return java.util.Map.of();
        return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db).query("""
                SELECT p.id, COALESCE(s.user_name, owner.user_name) AS student_name
                FROM t_practice p
                LEFT JOIN t_user s ON CAST(s.id AS CHAR) = p.student_code
                    AND s.tenant_id <=> p.tenant_id AND s.deleted = 0
                LEFT JOIN t_user owner ON owner.id = p.user_id AND owner.tenant_id <=> p.tenant_id
                    AND owner.deleted = 0 AND owner.user_no = p.student_code
                WHERE p.id IN (:ids)
                """, java.util.Map.of("ids", records.stream().map(Practice::getId).toList()), rs -> {
            var names = new java.util.HashMap<Long, String>();
            while (rs.next()) names.put(rs.getLong("id"), rs.getString("student_name"));
            return names;
        });
    }

    public Long studentTenant(Account account, Long studentId) {
        if (!account.platform()) return account.tenant();
        return db.query("SELECT tenant_id FROM t_user WHERE id = ? AND deleted = 0",
                rs -> rs.next() ? rs.getObject("tenant_id", Long.class) : null, studentId);
    }

    public boolean canRead(Account account, Practice practice) {
        if (practice == null || Boolean.TRUE.equals(practice.getDeleted())) return false;
        if (account.platform()) return true;
        if (!Objects.equals(practice.getTenantId(), account.tenant())) return false;
        String code = practice.getStudentCode();
        if (account.institutionAdmin() || account.user().toString().equals(code)) return true;
        return owns(account, practice) || managedStudents(account).stream().anyMatch(student -> student.id().equals(code));
    }

    public boolean canManage(Account account, Practice practice) {
        return account.platform() || Objects.equals(account.tenant(), practice.getTenantId())
                && (account.institutionAdmin() || owns(account, practice));
    }

    private boolean owns(Account account, Practice practice) {
        String code = practice.getStudentCode();
        return account.user().equals(practice.getUserId()) && (account.user().toString().equals(code)
                || db.queryForObject("""
                SELECT COUNT(*) FROM t_user WHERE id = ? AND user_no = ? AND deleted = 0
                """, Long.class, account.user(), code) > 0);
    }
}
