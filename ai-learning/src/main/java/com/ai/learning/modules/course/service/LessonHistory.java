package com.ai.learning.modules.course.service;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LessonHistory {
    private final JdbcTemplate db;
    private final StaffAccess access;

    public record Lesson(String id, String courseName, String teacherName, LocalDate date,
                         String startTime, String endTime, String classroom, int status,
                         boolean onLeave, int leaveCount, boolean canRequestLeave) {}

    public List<Lesson> mine(LocalDate from, LocalDate to, boolean history) {
        validateRange(from, to);
        Long tenant = access.tenant();
        Long user = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        String role = String.valueOf(TenantContext.getTenantName());
        if ("TEACHER".equals(role)) {
            return lessons(null, history ? " AND s.teacher_id = ? AND s.status = 4 "
                    : " AND s.teacher_id = ? ", tenant, tenant, from, to, user);
        }
        if (!"STUDENT".equals(role)) throw new BusinessException("只有教师和学生可查看个人课表");
        String past = """
                (s.status = 4 AND (
                    EXISTS (SELECT 1 FROM t_class_record r WHERE r.schedule_id = s.id
                        AND r.tenant_id = s.tenant_id AND r.student_id = ? AND r.deleted = 0 AND r.status IN (2, 4))
                    OR FIND_IN_SET(?, REPLACE(s.leave_student_ids, ' ', '')) > 0))
                """;
        if (history) return lessons(user, " AND " + past, tenant, tenant, from, to, user, user);
        return lessons(user, " AND (" + past + """
                OR (s.status IN (0, 1, 2, 3) AND (s.student_id = ? OR EXISTS (
                    SELECT 1 FROM t_class_user m WHERE m.class_id = s.class_id AND m.tenant_id = s.tenant_id
                        AND m.user_id = ? AND m.role_type = 'STUDENT' AND m.status = 1))))
                """, tenant, tenant, from, to, user, user, user, user);
    }

    public List<Lesson> institution(LocalDate from, LocalDate to) {
        access.requireAdmin();
        validateRange(from, to);
        return lessons(null, " AND s.status = 4 ", access.readTenant(), access.readTenant(), from, to);
    }

    public record TeachingRecords(LocalDate from, LocalDate to, List<Lesson> lessons) {}

    public TeachingRecords teachingRecords(Long teacherId, LocalDate from, LocalDate to) {
        Long teacher;
        Long tenant;
        if (access.isAdmin()) {
            access.requireAdmin();
            var selected = access.account(teacherId, "TEACHER");
            teacher = selected.getId();
            tenant = selected.getTenantId();
        } else {
            if (!"TEACHER".equals(TenantContext.getTenantName())) {
                throw new BusinessException("只有教师和机构管理员可查看授课记录");
            }
            teacher = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
            tenant = access.tenant();
        }
        if (from == null && to == null) {
            LocalDate latest = db.queryForObject("""
                    SELECT MAX(plan_date) FROM t_course_schedule
                    WHERE teacher_id = ? AND tenant_id <=> ? AND status = 4 AND deleted = 0
                    """, LocalDate.class, teacher, tenant);
            var month = latest == null ? java.time.YearMonth.now(java.time.ZoneId.of("Asia/Shanghai"))
                    : java.time.YearMonth.from(latest);
            from = month.atDay(1);
            to = month.atEndOfMonth();
        }
        validateRange(from, to);
        return new TeachingRecords(from, to, lessons(null, " AND s.status = 4 AND s.teacher_id = ? AND s.tenant_id <=> ?",
                tenant, tenant, from, to, teacher, tenant));
    }

    private void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || to.isAfter(from.plusYears(1))) {
            throw new BusinessException("请选择有效的日期范围，最长一年");
        }
    }

    private List<Lesson> lessons(Long student, String scope, Object... args) {
        var params = new java.util.ArrayList<Object>();
        params.add(student);
        params.add(student);
        java.util.Collections.addAll(params, args);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        return db.query("""
                SELECT s.id, s.course_name, u.user_name AS teacher_name, s.plan_date, s.start_time, s.end_time, s.classroom, s.status,
                    COALESCE(FIND_IN_SET(?, REPLACE(s.leave_student_ids, ' ', '')) > 0, FALSE)
                        OR EXISTS (SELECT 1 FROM t_class_record r WHERE r.schedule_id=s.id
                          AND r.tenant_id=s.tenant_id AND r.student_id=? AND r.deleted=0 AND r.status=4) AS on_leave,
                    s.leave_student_ids
                FROM t_course_schedule s
                LEFT JOIN t_user u ON u.id = s.teacher_id AND u.tenant_id = s.tenant_id
                WHERE (? IS NULL OR s.tenant_id = ?) AND s.deleted = 0 AND s.plan_date BETWEEN ? AND ?
                """ + scope
                + " ORDER BY s.plan_date, s.start_time, s.id",
                (rs, n) -> {
                    LocalDate date = rs.getObject("plan_date", LocalDate.class);
                    boolean onLeave = rs.getBoolean("on_leave");
                    int status = rs.getInt("status");
                    String leaveIds = rs.getString("leave_student_ids");
                    int leaveCount = student != null || leaveIds == null ? 0 : (int) java.util.Arrays.stream(leaveIds.split(","))
                            .map(String::strip).filter(id -> id.matches("[1-9]\\d*")).distinct().count();
                    return new Lesson(rs.getString("id"), rs.getString("course_name"), rs.getString("teacher_name"),
                            date, rs.getString("start_time"), rs.getString("end_time"), rs.getString("classroom"),
                            status, onLeave, leaveCount, student != null && !onLeave &&
                            (status == 1 || (status == 0 && !date.isBefore(today))));
                }, params.toArray());
    }
}
