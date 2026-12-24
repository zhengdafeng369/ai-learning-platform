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

/**
 * 练习模块的统一权限与租户判定入口：当前账号解析、学生可见范围、单条练习的可读/可管理判断。
 *
 * <p>角色口径：SUPER_ADMIN 为平台账号（跨租户）；ADMIN / TENANT_ADMIN / INSTITUTION_ADMIN 为机构管理员；
 * TEACHER 只能看自己绑定（t_teacher_student 有效期内）或在读班级内的学生；其余角色只能看自己。
 * 所有判断都基于「登录人 → 可见学生集合」这一模型，新增接口应复用这里的 canReadStudent / canRead / canManage，
 * 不要在各处单独拼权限 SQL。</p>
 *
 * <p>与本类相关的约定：canRead 会顺带排除已逻辑删除的练习；canManage 用于批改、重跑、删除等写操作，
 * 语义比 canRead 更严（要求学生属于本人或本机构管理员）。</p>
 */
@Component
@RequiredArgsConstructor
public class PracticeAccess {
    private final JdbcTemplate db;
    private final TeacherStudentScope studentScope;

    /** 登录账号视图：user 为用户 ID，tenant 为当前租户（可能为空），role 取 TenantContext 中的角色名。 */
    public record Account(Long user, Long tenant, String role) {
        public boolean platform() { return "SUPER_ADMIN".equals(role); }
        public boolean institutionAdmin() {
            return "ADMIN".equals(role) || "TENANT_ADMIN".equals(role) || "INSTITUTION_ADMIN".equals(role);
        }
    }
    public record Student(String id, String name) {}

    /**
     * 从安全上下文与租户上下文构造当前账号，必须在已认证的请求线程中调用。
     */
    public Account current() {
        return new Account((Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal(),
                TenantContext.getTenantId(), TenantContext.getTenantName());
    }

    /**
     * 当前账号在界面上的「我的学生」列表：教师走 TeacherStudentScope 的授权关系，其余角色退化为直接管理的学生。
     */
    public List<Student> managedStudents(Account account) {
        if ("TEACHER".equals(account.role())) {
            return studentScope.readableStudents(account.user(), account.tenant()).stream()
                    .map(student -> new Student(student.id().toString(), student.name())).toList();
        }
        return directlyManagedStudents(account);
    }

    /**
     * 按角色直接检索学生：平台账号取全平台，机构管理员取本机构，教师取绑定关系未过期且同机构的学生，
     * 租户为空或其它角色返回空列表。注意教师的绑定关系表按 teacher_code/student_code 关联，且带生效时间窗。
     */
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

    /**
     * 构造练习列表用的 student_code 过滤集合：指定了学生就只查该学生，
     * 否则为「本人 + 本人可见学生」，用于 SQL 的 IN 条件（空集合会导致查不到数据）。
     */
    public List<String> recordStudentCodes(Account account, Long requested) {
        if (requested != null) return List.of(requested.toString());
        var codes = new java.util.ArrayList<String>();
        codes.add(account.user().toString());
        if ("TEACHER".equals(account.role())) managedStudents(account).forEach(student -> codes.add(student.id()));
        return codes;
    }

    /**
     * 是否可查看该学生的数据：平台账号恒真，本人恒真，其余依赖可见学生集合。
     * 注意此方法不含租户比对，跨租户调用前应先用 studentTenant 取学生真实租户。
     */
    public boolean canReadStudent(Account account, Long studentId) {
        return account.platform() || account.user().equals(studentId) || managedStudents(account).stream()
                .anyMatch(student -> student.id().equals(studentId.toString()));
    }

    /**
     * 批量取练习对应的学生姓名：优先按 student_code 匹配用户，其次回退到上传者（历史数据中两者一致）。
     *
     * @return practiceId → 姓名，查不到的练习不会出现在 Map 中，调用方需容忍 null
     */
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

    /**
     * 取学生真实所属租户：非平台账号一律返回自己的租户，平台账号才去查目标学生所属机构。
     */
    public Long studentTenant(Account account, Long studentId) {
        if (!account.platform()) return account.tenant();
        return db.query("SELECT tenant_id FROM t_user WHERE id = ? AND deleted = 0",
                rs -> rs.next() ? rs.getObject("tenant_id", Long.class) : null, studentId);
    }

    /**
     * 是否可读取该练习：已删除或不存在一律 false；平台账号恒真；其余需同租户，
     * 再满足「机构管理员 / 本人学生编码 / 上传者本人 / 可见学生」之一。
     *
     * <p>由班级作业交卷产生的练习按作业范围单独判定：除管理员和交卷学生本人外，只有布置该作业的教师
     * 或目标班级的有效任课教师可读；其他教师即使能管理同一学生，也不能读取这份上传的作业。</p>
     */
    public boolean canRead(Account account, Practice practice) {
        if (practice == null || Boolean.TRUE.equals(practice.getDeleted())) return false;
        if (account.platform()) return true;
        if (!Objects.equals(practice.getTenantId(), account.tenant())) return false;
        String code = practice.getStudentCode();
        if (account.institutionAdmin() || account.user().toString().equals(code)) return true;
        AssignmentScope assignment = assignmentScope(practice.getId());
        if (assignment != null) {
            return "TEACHER".equals(account.role()) && canReadAssignment(account, assignment);
        }
        return owns(account, practice) || managedStudents(account).stream().anyMatch(student -> student.id().equals(code));
    }

    /**
     * 教师端练习列表的作业范围过滤。普通练习仍沿用学生范围；作业交卷练习只保留本人布置
     * 或目标班级由本人任教的记录，避免列表泄露其他教师布置的上传作业。
     */
    public void restrictAssignmentRead(
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Practice> wrapper, Account account) {
        if (!"TEACHER".equals(account.role())) return;
        wrapper.apply("""
                (NOT EXISTS (SELECT 1 FROM t_class_paper_submission assignment_submission
                             WHERE assignment_submission.practice_id = t_practice.id)
                 OR EXISTS (SELECT 1 FROM t_class_paper_submission assignment_submission
                            JOIN t_class_paper_assignment assignment
                              ON assignment.id = assignment_submission.assignment_id
                             AND assignment.tenant_id = t_practice.tenant_id
                            WHERE assignment_submission.practice_id = t_practice.id
                              AND (assignment.teacher_id = {0}
                                   OR (assignment.class_id IS NOT NULL AND EXISTS (
                                       SELECT 1 FROM t_class_user class_teacher
                                       JOIN t_class class_row
                                         ON class_row.id = class_teacher.class_id
                                        AND class_row.tenant_id = class_teacher.tenant_id
                                        AND class_row.deleted = 0
                                       WHERE class_teacher.class_id = assignment.class_id
                                         AND class_teacher.tenant_id = assignment.tenant_id
                                         AND class_teacher.user_id = {1}
                                         AND class_teacher.status = 1
                                         AND class_teacher.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER'))))))
                """, account.user(), account.user());
    }

    /** 作业交卷产生的练习归属信息：责任教师与发布目标班级（教师个人练习时班级为空）。 */
    record AssignmentScope(long teacherId, Long classId) {}

    private AssignmentScope assignmentScope(Long practiceId) {
        if (practiceId == null) return null;
        return db.query("""
                SELECT assignment.teacher_id, assignment.class_id
                FROM t_class_paper_submission assignment_submission
                JOIN t_class_paper_assignment assignment ON assignment.id = assignment_submission.assignment_id
                WHERE assignment_submission.practice_id = ?
                """, rs -> rs.next()
                ? new AssignmentScope(rs.getLong(1), rs.getObject(2, Long.class)) : null, practiceId);
    }

    /** 布置作业的教师与目标班级的有效班主任/助教可读；其他教师不可读。 */
    private boolean canReadAssignment(Account account, AssignmentScope assignment) {
        if (Objects.equals(assignment.teacherId(), account.user())) return true;
        if (assignment.classId() == null) return false;
        return Boolean.TRUE.equals(db.query("""
                SELECT EXISTS (
                    SELECT 1 FROM t_class_user class_teacher
                    JOIN t_class class_row
                      ON class_row.id = class_teacher.class_id
                     AND class_row.tenant_id = class_teacher.tenant_id
                     AND class_row.deleted = 0
                    WHERE class_teacher.class_id = ?
                      AND class_teacher.tenant_id = ?
                      AND class_teacher.user_id = ?
                      AND class_teacher.status = 1
                      AND class_teacher.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER')
                )
                """, rs -> rs.next() && rs.getBoolean(1), assignment.classId(), account.tenant(), account.user()));
    }

    /**
     * 是否可管理（批改、重跑、删除、提交识别反馈）该练习：平台账号恒真；
     * 其余需同租户且为机构管理员或上传者本人。教师代学生上传的练习不在此范围内。
     * 注意本方法不校验练习是否已删除，调用方通常先 getById 再判断。
     */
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
