package com.ai.learning.modules.teacherStudent.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 教师可见学生范围的计算规则，供学生名单、学情与统计类查询复用。
 *
 * <p>「可见」包含两条路径：有效的师生直接绑定关系，或该教师是其所在班级的
 * 班主任/任课教师。两条路径都要求教师本人启用、学生未删除且同属一个机构，
 * 绑定关系还需在生效时间区间内。</p>
 */
@Component
@RequiredArgsConstructor
public class TeacherStudentScope {
    private final JdbcTemplate db;

    /** 可见学生条目，仅含主键与姓名。 */
    public record Student(Long id, String name) {}

    /** 学生名单与学情读取共用班级和直接绑定范围，每一级关联均限定在教师所属机构。 */
    public List<Student> readableStudents(Long teacherId, Long tenantId) {
        if (teacherId == null || tenantId == null || tenantId <= 0) return List.of();
        return db.query("""
                SELECT u.id, u.user_name FROM t_user u
                JOIN t_user teacher ON teacher.id = ? AND teacher.tenant_id = u.tenant_id
                    AND teacher.role = 'TEACHER' AND teacher.status = 1 AND teacher.deleted = 0
                WHERE u.tenant_id = ? AND u.role = 'STUDENT' AND u.deleted = 0
                AND (EXISTS (
                    SELECT 1 FROM t_teacher_student r WHERE r.teacher_code = teacher.id
                        AND r.student_code = u.id AND r.bind_status = 1
                        AND (r.org_code IS NULL OR r.org_code = u.tenant_id)
                        AND (r.start_time IS NULL OR r.start_time <= NOW())
                        AND (r.end_time IS NULL OR r.end_time >= NOW())
                ) OR EXISTS (
                    SELECT 1 FROM t_class_user member
                    JOIN t_class c ON c.id = member.class_id AND c.tenant_id = member.tenant_id AND c.deleted = 0
                    JOIN t_class_user staff ON staff.class_id = c.id AND staff.tenant_id = c.tenant_id
                    WHERE member.user_id = u.id AND member.tenant_id = u.tenant_id
                        AND member.role_type = 'STUDENT' AND member.status = 1
                        AND staff.user_id = teacher.id AND staff.status = 1
                        AND staff.role_type IN ('HEAD_TEACHER', 'ASSISTANT_TEACHER')
                ))
                ORDER BY u.user_name, u.id
                """, (rs, n) -> new Student(rs.getLong("id"), rs.getString("user_name")), teacherId, tenantId);
    }
}
