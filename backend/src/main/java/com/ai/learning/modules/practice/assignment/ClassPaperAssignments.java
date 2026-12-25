package com.ai.learning.modules.practice.assignment;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import com.ai.learning.modules.practice.service.PracticeAccess;
import java.util.List;
import java.util.Map;

/**
 * 班级试卷与练习作业服务：教师保存组卷草稿、发布到班级、把收藏题分配给指定学生，
 * 学生查看被分配的试卷并按交卷状态回写练习 ID。
 *
 * <p>角色与租户：所有方法先调用 {@link #actor(String)}，要求 TenantContext 中的角色名与期望角色一致
 * （TEACHER / STUDENT）且租户有效，随后每条 SQL 都显式带 tenant_id 与 teacher_id/student_id。
 * 也就是说这里不依赖租户拦截器，新增 SQL 必须自己带上租户条件，否则会跨机构泄露。
 * 教师只能读取本人布置的作业或本班已发布作业；其他教师布置且不属于本人任教班级的作业不可见。</p>
 *
 * <p>数据结构：草稿存在 t_class_paper_assignment.draft 的 JSON 中，题目在 blueprint.rows（题位：类型、分值）
 * 与 blueprint.items（第 i 项对应第 i 个题位）中成对出现，发布时严格校验数量与顺序；
 * 交卷状态通过 t_class_paper_submission.practice_id 关联到批改记录。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassPaperAssignments {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final PracticeAccess access;

    public record Summary(String id, String title, String className, String publishedAt, String practiceId, LocalDateTime dueAt, String subject, Integer practiceStatus, boolean practicePartial, String claimedAt, String sourceType) {}
    /** 原卷文件：source_file 里的存储路径 + 给下载用的文件名。 */
    public record PaperDocument(String path, String name) {}
    public record ClassOption(String id, String name) {}
    public record Submission(String studentId, String name, String submittedAt, String claimedAt) {}
    public record Draft(String title, JsonNode state) {}
    public record Heading(String title, String subject, Long previousPracticeId) {}
    public record Question(int id, String type, double score, String stem, List<String> choices, JsonNode shape, JsonNode figure,
                           String group, String material) {}
    /** 教师上传文档解析出的题目；answer 可为空（学生版试卷通常不含答案），批改时自动求解或转人工判分。 */
    public record ParsedQuestion(int no, String type, String stem, List<String> choices, String answer, double score,
                                 String questionKey) {}
    /** 大题：标题 + 材料（阅读短文、完形/语法填空正文）+ 小问。 */
    public record ParsedGroup(String title, String material, List<ParsedQuestion> questions,
                              com.fasterxml.jackson.databind.JsonNode quality) {}

    record Actor(long id, long tenant) {}
    /**
     * 解析当前登录教师/学生与其租户，并校验租户上下文里的角色名与 role 一致。
     *
     * @param role 期望角色，取值为 "TEACHER" 或 "STUDENT"
     * @throws BusinessException 角色不匹配或租户无效（例如管理员、未登录、跨角色调用）
     */
    Actor actor(String role) {
        Long tenant = TenantContext.getTenantId();
        if (!role.equals(TenantContext.getTenantName()) || tenant == null || tenant <= 0) {
            throw new BusinessException("当前账号无权操作班级试卷");
        }
        return new Actor((Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal(), tenant);
    }

    /** 角色名，用于区分教师与机构管理员的不同数据范围。 */
    String roleName() {
        return String.valueOf(TenantContext.getTenantName());
    }

    /**
     * 可以布置作业的角色：教师与机构管理员（含租户管理员）。
     * 管理员没有「任教班级」，其可见班级按机构范围放大，见 {@link #classes()}。
     */
    Actor staffActor() {
        String role = roleName();
        if (!List.of("TEACHER", "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN").contains(role)) {
            throw new BusinessException("当前账号无权布置作业");
        }
        Long tenant = TenantContext.getTenantId();
        if (tenant == null || tenant <= 0) throw new BusinessException("当前账号无权布置作业");
        return new Actor((Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal(), tenant);
    }

    /**
     * 可发布班级：教师只看到自己担任班主任/助教的班级，机构管理员可看到本机构全部班级。
     */
    public List<ClassOption> classes() {
        Actor staff = staffActor();
        if (!"TEACHER".equals(roleName())) {
            return db.query("""
                SELECT c.id, c.class_name FROM t_class c
                WHERE c.tenant_id=? AND c.deleted=0 ORDER BY c.class_name, c.id
                """, (rs, n) -> new ClassOption(rs.getString(1), rs.getString(2)), staff.tenant);
        }
        return db.query("""
            SELECT DISTINCT c.id, c.class_name FROM t_class c
            JOIN t_class_user m ON m.class_id=c.id AND m.tenant_id=c.tenant_id
            WHERE c.tenant_id=? AND c.deleted=0 AND m.user_id=? AND m.status=1
              AND m.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER')
            ORDER BY c.class_name, c.id
            """, (rs, n) -> new ClassOption(rs.getString(1), rs.getString(2)), staff.tenant, staff.id);
    }

    /**
     * 当前账号可见的作业列表：教师可见本人创建的作业（含草稿）以及本班已发布的作业；
     * 机构管理员看到本机构全部作业。
     */
    public List<Summary> teacherPapers() {
        Actor staff = staffActor();
        if (!"TEACHER".equals(roleName())) {
            return db.query("""
                SELECT a.id,a.title,c.class_name,a.published_at,NULL,a.due_at,JSON_UNQUOTE(JSON_EXTRACT(a.draft, '$.subject')),NULL,FALSE,NULL,a.source_type
                FROM t_class_paper_assignment a
                LEFT JOIN t_class c ON c.id=a.class_id AND c.tenant_id=a.tenant_id
                WHERE a.tenant_id=? ORDER BY a.updated_at DESC, a.id DESC
                """, this::summary, staff.tenant);
        }
        return db.query("""
            SELECT a.id,a.title,c.class_name,a.published_at,NULL,a.due_at,JSON_UNQUOTE(JSON_EXTRACT(a.draft, '$.subject')),NULL,FALSE,NULL,a.source_type FROM t_class_paper_assignment a
            LEFT JOIN t_class c ON c.id=a.class_id AND c.tenant_id=a.tenant_id
            WHERE a.tenant_id=? AND (
                a.teacher_id=?
                OR (a.published_at IS NOT NULL AND a.class_id IS NOT NULL AND EXISTS (
                    SELECT 1 FROM t_class_user class_teacher
                    JOIN t_class class_row
                      ON class_row.id=class_teacher.class_id
                     AND class_row.tenant_id=class_teacher.tenant_id
                     AND class_row.deleted=0
                    WHERE class_teacher.class_id=a.class_id
                      AND class_teacher.tenant_id=a.tenant_id
                      AND class_teacher.user_id=?
                      AND class_teacher.status=1
                      AND class_teacher.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER')
                ))
            )
            ORDER BY a.updated_at DESC, a.id DESC
            """, this::summary, staff.tenant, staff.id, staff.id);
    }

    /**
     * 当前学生收到的作业列表（只含已发布的），附带交卷练习的批改状态。
     *
     * <p>practicePartial = true 表示练习已完成（status = 2）但存在失败页或未判分题，
     * 前端需提示「部分题待核」；practiceId 为空表示尚未交卷。</p>
     */
    public List<Summary> studentPapers() {
        Actor student = actor("STUDENT");
        return db.query("""
            SELECT a.id,a.title,c.class_name,a.published_at,s.practice_id,a.due_at,JSON_UNQUOTE(JSON_EXTRACT(a.draft, '$.subject')),p.status,
                   p.status=2 AND (NULLIF(p.failed_pages,'') IS NOT NULL OR EXISTS (
                       SELECT 1 FROM t_student_answer a WHERE a.exam_activity_id=p.id
                           AND a.student_code=p.student_code AND a.grade_status='ungraded')),
                   s.claimed_at, a.source_type
            FROM t_class_paper_submission s
            JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            LEFT JOIN t_class c ON c.id=a.class_id AND c.tenant_id=a.tenant_id
            LEFT JOIN t_practice p ON p.id=s.practice_id AND p.tenant_id=a.tenant_id AND p.deleted=0
            WHERE a.tenant_id=? AND s.student_id=? AND a.published_at IS NOT NULL
            ORDER BY a.published_at DESC,a.id DESC
            """, this::summary, student.tenant, student.id);
    }

    /**
     * 当前学生是否存在可提交/补传的已发布作业，供学生上传前的门槛检查。
     * 口径与班级试卷列表的待交状态一致：尚未提交且未过截止时间，或上次批改失败可补传。
     */
    public boolean hasPendingAssignmentForUpload() {
        Actor student = actor("STUDENT");
        Boolean pending = db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM t_class_paper_submission s
                    JOIN t_class_paper_assignment a ON a.id=s.assignment_id
                    LEFT JOIN t_practice p
                      ON p.id=s.practice_id AND p.tenant_id=a.tenant_id AND p.deleted=0
                    WHERE s.student_id=? AND a.tenant_id=? AND a.published_at IS NOT NULL
                      AND ((s.practice_id IS NULL AND (a.due_at IS NULL OR a.due_at > ?))
                           OR p.status=3)
                )
                """, Boolean.class, student.id, student.tenant, shanghaiNow());
        return Boolean.TRUE.equals(pending);
    }

    /**
     * 校验指定作业对当前学生仍是待完成状态；不是待完成作业时直接拒绝上传。
     * 该查询不替代后续带行锁的 {@link #lockForUpload(long)}，后者仍是并发提交的唯一仲裁。
     */
    public void requirePendingAssignmentForUpload(long assignmentId) {
        Actor student = actor("STUDENT");
        Boolean pending = db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM t_class_paper_submission s
                    JOIN t_class_paper_assignment a ON a.id=s.assignment_id
                    LEFT JOIN t_practice p
                      ON p.id=s.practice_id AND p.tenant_id=a.tenant_id AND p.deleted=0
                    WHERE s.assignment_id=? AND s.student_id=? AND a.tenant_id=?
                      AND a.published_at IS NOT NULL
                      AND ((s.practice_id IS NULL AND (a.due_at IS NULL OR a.due_at > ?))
                           OR p.status=3)
                )
                """, Boolean.class, assignmentId, student.id, student.tenant, shanghaiNow());
        if (!Boolean.TRUE.equals(pending)) {
            throw new BusinessException("这份作业不是待完成状态，无法上传");
        }
    }

    private Summary summary(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Summary(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDateTime.class),
                SubjectRules.schoolSubject(java.util.Objects.toString(rs.getString(7), "JHighSchool_Math")), rs.getObject(8, Integer.class), rs.getBoolean(9),
                rs.getString(10), rs.getString(11));
    }

    public record ClassReport(String assignmentId, String className, String title, long assigned, long submitted,
                              long completed, long failed, long correct, long wrong, long partial, JsonNode questionTypes, JsonNode commonMistakes) {}

    /**
     * 班级作业统计报告：应交/已交/完成/失败/部分完成人数与按题型、按题号的高频错误。
     *
     * <p>仅平台账号与机构管理员可调用；className 按子串匹配（LOCATE，空串表示不限），最多返回最近 100 份已发布作业。
     * 「错误」口径直接复用 LearningHistory.MISTAKE 片段，改口径时需同步错题统计，避免两处数据不一致。</p>
     *
     * @param className 班级名称关键字，null/空白表示全部班级
     */
    public List<ClassReport> reports(String className) {
        var account = access.current();
        if (!account.platform() && !account.institutionAdmin()) throw new BusinessException("无权查看班级报告");
        return db.query("""
                WITH papers AS (
                    SELECT a.id, a.tenant_id, a.title, c.class_name
                    FROM t_class_paper_assignment a JOIN t_class c ON c.id=a.class_id AND c.tenant_id=a.tenant_id
                    WHERE a.published_at IS NOT NULL AND c.deleted=0 AND (? OR a.tenant_id=?)
                      AND LOCATE(?, c.class_name)>0
                    ORDER BY a.published_at DESC, a.id DESC LIMIT 100
                ), submissions AS (
                    SELECT a.id, s.student_id, s.practice_id, p.status, p.student_code,
                           p.status=2 AND (NULLIF(p.failed_pages,'') IS NOT NULL OR EXISTS (
                               SELECT 1 FROM t_student_answer answer WHERE answer.exam_activity_id=p.id
                                 AND answer.student_code=p.student_code AND answer.grade_status='ungraded')) AS partial
                    FROM papers a
                    JOIN t_class_paper_submission s ON s.assignment_id=a.id
                    LEFT JOIN t_practice p ON p.id=s.practice_id AND p.tenant_id=a.tenant_id AND p.deleted=0
                ), graded_answers AS (
                    SELECT s.id, q.type, q.question_no,
                        CASE WHEN a.is_correct=1 AND COALESCE(a.grade_status,'') NOT IN ('ungraded','blank')
                             THEN 1 ELSE 0 END AS correct,
                        CASE WHEN
                """ + com.ai.learning.modules.practice.service.LearningHistory.MISTAKE + """
                             THEN 1 ELSE 0 END AS wrong
                    FROM submissions s JOIN t_student_answer a ON a.exam_activity_id=s.practice_id AND a.student_code=s.student_code
                    JOIN t_question q ON q.id=a.question_id AND q.exam_activity_id=s.practice_id AND q.deleted=0
                    WHERE s.status=2
                ), outcomes AS (
                    SELECT id, SUM(correct) AS correct, SUM(wrong) AS wrong FROM graded_answers GROUP BY id
                ), by_type AS (
                    SELECT id, type, SUM(correct) AS correct, SUM(wrong) AS wrong FROM graded_answers GROUP BY id, type
                ), by_question AS (
                    SELECT id, question_no, SUM(wrong) AS wrong FROM graded_answers
                    GROUP BY id, question_no HAVING SUM(wrong)>1
                ), types AS (
                    SELECT id, JSON_ARRAYAGG(JSON_OBJECT('type',type,'correct',correct,'wrong',wrong)) AS details
                    FROM by_type GROUP BY id
                ), common_mistakes AS (
                    SELECT id, JSON_ARRAYAGG(JSON_OBJECT('questionNo',question_no,'wrong',wrong)) AS details
                    FROM by_question GROUP BY id
                ), counts AS (
                    SELECT id, COUNT(*) AS assigned, COUNT(practice_id) AS submitted,
                           SUM(status=2 AND NOT partial) AS completed, SUM(status=3) AS failed, SUM(partial) AS partial
                    FROM submissions GROUP BY id
                )
                SELECT p.id, p.class_name, p.title, c.assigned, c.submitted, c.completed, c.failed, o.correct, o.wrong, c.partial,
                       COALESCE(t.details, JSON_ARRAY()), COALESCE(m.details, JSON_ARRAY())
                FROM papers p LEFT JOIN counts c ON c.id=p.id LEFT JOIN outcomes o ON o.id=p.id
                LEFT JOIN types t ON t.id=p.id LEFT JOIN common_mistakes m ON m.id=p.id
                ORDER BY p.id DESC
                """, (rs, row) -> new ClassReport(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8), rs.getLong(9),
                rs.getLong(10), parse(rs.getString(11)), parse(rs.getString(12))),
                account.platform(), account.tenant(),
                className == null || className.isBlank() ? "" : className.strip());
    }

    /**
     * 读取当前教师的未发布草稿；已发布或不属于该教师时抛业务异常（不返回空）。
     */
    public Draft draft(long id) {
        return readDraft(id, staffActor(), false);
    }

    private Draft readDraft(long id, Actor teacher, boolean lock) {
        return db.query("""
            SELECT title,draft FROM t_class_paper_assignment
            WHERE id=? AND tenant_id=? AND teacher_id=? AND published_at IS NULL
            """ + (lock ? " FOR UPDATE" : ""), (rs, n) -> new Draft(rs.getString(1), parse(rs.getString(2))), id, teacher.tenant, teacher.id)
            .stream().findFirst().orElseThrow(() -> new BusinessException("草稿不存在或已发布"));
    }

    /**
     * 新建（id 为 null）或更新组卷草稿，返回作业 ID 字符串。
     *
     * <p>校验：标题 1–120 字、草稿必须是 JSON 对象且序列化后不超过 1MB、学科需可识别；已发布的作业不能改。
     * 更新使用带 published_at IS NULL 的条件更新，影响行数不为 1 即视为并发发布，抛业务异常要求重新打开。</p>
     */
    public String save(Long id, Draft draft) {
        Actor teacher = staffActor();
        String title = draft.title() == null ? "" : draft.title().strip();
        if (title.isEmpty() || title.length() > 120 || draft.state() == null || !draft.state().isObject()) {
            throw new BusinessException("请输入 1–120 字的试卷名称并保留组卷草稿");
        }
        SubjectRules.schoolSubject(draft.state().path("subject").asText("JHighSchool_Math"));
        String content = draft.state().toString();
        if (content.length() > 1_000_000) throw new BusinessException("草稿内容过大");
        if (id == null) {
            id = new SimpleJdbcInsert(db).withTableName("t_class_paper_assignment")
                    .usingColumns("tenant_id", "teacher_id", "title", "draft").usingGeneratedKeyColumns("id")
                    .executeAndReturnKey(Map.of("tenant_id", teacher.tenant, "teacher_id", teacher.id,
                            "title", title, "draft", content)).longValue();
        } else if (db.update("""
                UPDATE t_class_paper_assignment SET title=?, draft=?, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND tenant_id=? AND teacher_id=? AND published_at IS NULL
                """, title, content, id, teacher.tenant, teacher.id) != 1) {
            throw new BusinessException("草稿不存在或已发布");
        }
        log.info("班级试卷草稿保存 tenantId={}, teacherId={}, assignmentId={}", teacher.tenant, teacher.id, id);
        return id.toString();
    }

    /** 发布时固定名单和试卷，后续交卷状态通过名单与练习编号关联。 */
    @Transactional
    public void publish(long id, long classId) {
        Actor teacher = staffActor();
        if (classes().stream().noneMatch(c -> c.id().equals(Long.toString(classId)))) {
            throw new BusinessException("请选择自己任教的班级");
        }
        Draft draft = readDraft(id, teacher, true);
        questions(draft.state());
        if (db.update("""
            UPDATE t_class_paper_assignment SET class_id=?,published_at=CURRENT_TIMESTAMP
            WHERE id=? AND tenant_id=? AND teacher_id=? AND published_at IS NULL
            """, classId, id, teacher.tenant, teacher.id) != 1) {
            throw new BusinessException("草稿已更新或发布，请重新打开");
        }
        int count = db.update("""
            INSERT INTO t_class_paper_submission(assignment_id,student_id,student_name)
            SELECT DISTINCT ?,u.id,u.user_name FROM t_class_user m
            JOIN t_user u ON u.id=m.user_id AND u.tenant_id=m.tenant_id
            WHERE m.class_id=? AND m.tenant_id=? AND m.status=1 AND m.role_type='STUDENT'
              AND u.role='STUDENT' AND u.status=1 AND u.deleted=0
            """, id, classId, teacher.tenant);
        if (count == 0) throw new BusinessException("该班级暂无可交卷学生");
        // 一条通知 + 名单目标行：只有名单内的学生能看到，避免给全机构学生刷屏。
        long noticeId = new SimpleJdbcInsert(db).withTableName("t_system_notice")
                .usingColumns("scope_id", "audience", "title", "body", "link_url").usingGeneratedKeyColumns("id")
                .executeAndReturnKey(Map.of("scope_id", teacher.tenant, "audience", "STUDENT",
                        "title", cut("新作业：" + draft.title(), 100),
                        "body", "老师布置了「" + draft.title() + "」，请到「智能批改」里的「班级试卷与练习」点「认领并打印」，完成后提交作业照片。",
                        "link_url", "/exam/class-papers")).longValue();
        db.update("""
            INSERT INTO t_class_paper_notice_target(notice_id,student_id)
            SELECT ?, student_id FROM t_class_paper_submission WHERE assignment_id=?
            """, noticeId, id);
        log.info("班级试卷发布 tenantId={}, teacherId={}, assignmentId={}, classId={}, students={}",
                teacher.tenant, teacher.id, id, classId, count);
    }

    /** 通知标题最长 100 字，超长时截断，避免因标题校验导致发布回滚。 */
    private static String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 可分配给班级名单或教师已绑定的学生，所有查询都限定在当前机构。 */
    /**
     * 当前教师可分配练习的学生 = 其直接管理的学生 ∪ 其任教班级内的在读学生（按 ID 去重）。
     * 用于收藏题分配的学生选择列表。
     */
    public List<PracticeAccess.Student> assignableStudents() {
        Actor teacher = staffActor();
        var students = new java.util.LinkedHashMap<String, PracticeAccess.Student>();
        access.directlyManagedStudents(access.current()).forEach(student -> students.put(student.id(), student));
        db.query("""
            SELECT DISTINCT u.id,u.user_name FROM t_user u
            JOIN t_class_user s ON s.user_id=u.id AND s.tenant_id=u.tenant_id
            JOIN t_class c ON c.id=s.class_id AND c.tenant_id=s.tenant_id
            JOIN t_class_user t ON t.class_id=c.id AND t.tenant_id=c.tenant_id
            WHERE u.tenant_id=? AND t.user_id=? AND c.deleted=0 AND u.deleted=0 AND u.status=1 AND u.role='STUDENT'
              AND s.role_type='STUDENT' AND s.status=1 AND t.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER') AND t.status=1
            ORDER BY u.user_name,u.id
            """, (rs, n) -> new PracticeAccess.Student(rs.getString(1), rs.getString(2)), teacher.tenant, teacher.id)
            .forEach(student -> students.put(student.id(), student));
        return List.copyOf(students.values());
    }

    /**
     * 把一条收藏题作为练习分配给单个学生，等价于只含一个收件人的批量版本。
     */
    @Transactional
    public String assignFavorite(long favoriteId, long studentId, String title, LocalDateTime due) {
        return assignFavorite(favoriteId, List.of(studentId), title, due);
    }

    /** 一份练习共享同一截止时间，名单、通知在同一事务中提交。 */
    @Transactional
    public String assignFavorite(long favoriteId, List<Long> studentIds, String title, LocalDateTime due) {
        Actor teacher = staffActor();
        if (due == null || !due.isAfter(shanghaiNow()) || title == null || title.isBlank() || title.length() > 90) {
            throw new BusinessException("请填写 1–90 字练习名称和未来的截止时间");
        }
        if (studentIds == null || studentIds.isEmpty() || studentIds.stream().anyMatch(java.util.Objects::isNull))
            throw new BusinessException("请至少选择一名学生");
        var recipients = new java.util.LinkedHashSet<>(studentIds);
        var allowed = assignableStudents().stream().map(student -> Long.valueOf(student.id())).collect(java.util.stream.Collectors.toSet());
        if (!allowed.containsAll(recipients)) throw new BusinessException("请选择本人负责的学生");
        JsonNode exercise = db.query("""
            SELECT JSON_REMOVE(question,'$.sourcePracticeId','$.sourceQuestionId')
            FROM t_teacher_question_favorite WHERE id=? AND teacher_id=? AND tenant_id=?
            """, (rs, n) -> parse(rs.getString(1)), favoriteId, teacher.id, teacher.tenant)
            .stream().findFirst().orElseThrow(() -> new BusinessException("收藏题不存在"));
        if (exercise.path("needsFigure").asBoolean() && !exercise.path("shape").isObject() && !exercise.path("figure").isObject()) {
            throw new BusinessException("该题依赖图形，请先补齐可打印的题图");
        }
        var state = json.createObjectNode().put("subject", exercise.path("subject").asText("JHighSchool_Math"));
        var blueprint = state.putObject("blueprint");
        blueprint.putArray("rows").addObject().put("id", 1).put("type", exercise.path("type").asText()).put("score", 10);
        blueprint.putArray("items").addObject().put("id", 1).set("exercise", exercise);
        questions(state);
        long id = Long.parseLong(save(null, new Draft(title, state)));
        db.update("UPDATE t_class_paper_assignment SET published_at=CURRENT_TIMESTAMP,due_at=? WHERE id=?", due, id);
        var notice = new SimpleJdbcInsert(db).withTableName("t_system_notice")
                .usingColumns("scope_id", "audience", "title", "body").usingGeneratedKeyColumns("id");
        for (long studentId : recipients) {
            if (db.update("""
                INSERT INTO t_class_paper_submission(assignment_id,student_id,student_name)
                SELECT ?,id,user_name FROM t_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=1 AND role='STUDENT'
                """, id, studentId, teacher.tenant) != 1) throw new BusinessException("学生账号已停用或移出机构");
            long noticeId = notice.executeAndReturnKey(Map.of("scope_id", teacher.tenant, "audience", "STUDENT",
                    "title", "新练习：" + title.strip(), "body", "请于北京时间 " + due.toString().replace('T', ' ')
                            + " 前到「智能批改 → 班级试卷与练习」下载并提交纸质练习。")).longValue();
            db.update("INSERT INTO t_class_paper_notice_target(notice_id,student_id) VALUES (?,?)", noticeId, studentId);
        }
        log.info("收藏题分配 tenantId={}, teacherId={}, favoriteId={}, assignmentId={}, recipientCount={}",
                teacher.tenant, teacher.id, favoriteId, id, recipients.size());
        return Long.toString(id);
    }

    /**
     * 用上传文档解析出的题目直接布置作业：建草稿 → 发布到班级 → 记录来源文件与截止时间。
     *
     * <p>题目要求：题干非空、题型合法、分值大于 0、选择题 2–4 个选项。答案允许留空：
     * 教师上传的通常是学生版试卷，本身不含答案；空答案的题在批改时记为待人工判分，不影响发布。
     * 任何一条不满足都抛业务异常，不产生草稿与名单。</p>
     *
     * @param title    作业名称（1–120 字）
     * @param subject  学科编码，空值按初中数学处理
     * @param classId  发布到的班级，必须是当前账号可见班级
     * @param due      截止时间，可空
     * @param fileName 原始文件名，仅用于追溯
     * @param questions 已由教师校对过的题目列表
     * @return 新作业 ID
     */
    @Transactional
    public String importDocument(String title, String subject, long classId, LocalDateTime due,
                                 String fileName, String storedPath, List<ParsedGroup> groups) {
        Actor staff = staffActor();
        String paperTitle = title == null ? "" : title.strip();
        if (paperTitle.isEmpty() || paperTitle.length() > 120) throw new BusinessException("请输入 1–120 字的作业名称");
        if (groups == null || groups.isEmpty()) throw new BusinessException("请先上传并解析试卷");
        int total = groups.stream().mapToInt(group -> group.questions() == null ? 0 : group.questions().size()).sum();
        if (total == 0) throw new BusinessException("请先上传并解析试卷");
        if (total > 100) throw new BusinessException("单份作业最多 100 题");
        if (due != null && !due.isAfter(shanghaiNow())) throw new BusinessException("截止时间必须晚于当前时间");
        String schoolSubject = SubjectRules.schoolSubject(subject == null || subject.isBlank() ? "JHighSchool_Math" : subject);

        var state = json.createObjectNode().put("subject", schoolSubject);
        var blueprint = state.putObject("blueprint");
        var rows = blueprint.putArray("rows");
        var items = blueprint.putArray("items");
        int index = 0;
        for (ParsedGroup group : groups) {
            if (group.questions() == null) continue;
            String groupTitle = group.title() == null ? "" : group.title().strip();
            String material = group.material() == null ? "" : group.material().strip();
            for (ParsedQuestion question : group.questions()) {
                index++;
                String stem = question.stem() == null ? "" : question.stem().strip();
                String answer = question.answer() == null ? "" : question.answer().strip();
                String type = question.type() == null ? "" : question.type().strip();
                if (stem.isEmpty()) throw new BusinessException("第 " + index + " 题缺少题干");
                if (!List.of("选择题", "填空题", "判断题", "计算题", "解答题", "作文题").contains(type)) {
                    throw new BusinessException("第 " + index + " 题题型无效");
                }
                if (question.score() <= 0) throw new BusinessException("第 " + index + " 题分值必须大于 0");
                List<String> choices = question.choices() == null ? List.of() : question.choices();
                if ("选择题".equals(type) && (choices.size() < 2 || choices.size() > 7
                        || choices.stream().anyMatch(choice -> choice == null || choice.isBlank())))
                    throw new BusinessException("第 " + index + " 题需要 2–7 个有效选项");
                rows.addObject().put("id", index).put("type", type).put("score", question.score());
                var exercise = items.addObject().put("id", index).putObject("exercise");
                // 行 id 保持发布页的稳定顺序；题号是试卷印刷号，不能因教师删题而丢失。
                exercise.put("number", question.no());
                if (question.questionKey() != null && !question.questionKey().isBlank()) {
                    exercise.put("questionKey", question.questionKey());
                }
                exercise.put("stem", stem);
                var choiceArray = exercise.putArray("choices");
                choices.forEach(choiceArray::add);
                exercise.put("answer", answer);
                exercise.put("explanation", "");
                exercise.put("group", groupTitle);
                exercise.put("material", material);
                exercise.putNull("shape");
            }
        }
        long id = Long.parseLong(save(null, new Draft(paperTitle, state)));
        db.update("UPDATE t_class_paper_assignment SET source_type='document', source_file=? WHERE id=?",
                storedPath == null || storedPath.isBlank() ? fileName : storedPath, id);
        publish(id, classId);
        if (due != null) db.update("UPDATE t_class_paper_assignment SET due_at=? WHERE id=?", due, id);
        log.info("文档作业发布 tenantId={}, staffId={}, assignmentId={}, file={}, stored={}, groups={}, questions={}",
                staff.tenant, staff.id, id, fileName, storedPath, groups.size(), total);
        return Long.toString(id);
    }

    /**
     * 原卷文件路径与下载文件名，供学生打印原卷。
     *
     * <p>权限：教师可取本人布置的作业，或本班已发布作业；机构管理员限本机构；
     * 学生必须已收到该作业（有交卷名单行），防止通过枚举 id 下载其他班级的试卷。</p>
     */
    public PaperDocument document(long id) {
        Long tenant = TenantContext.getTenantId();
        if (tenant == null || tenant <= 0) throw new BusinessException("当前账号无权查看该试卷");
        Long uid = (Long) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        String role = roleName();
        List<Map<String, Object>> rows;
        if ("STUDENT".equals(role)) {
            rows = db.queryForList("""
                    SELECT a.source_file, a.title FROM t_class_paper_assignment a
                    JOIN t_class_paper_submission s ON s.assignment_id=a.id AND s.student_id=?
                    WHERE a.id=? AND a.tenant_id=? AND a.published_at IS NOT NULL
                    """, uid, id, tenant);
        } else if ("TEACHER".equals(role)) {
            rows = db.queryForList("""
                    SELECT a.source_file, a.title FROM t_class_paper_assignment a
                    WHERE a.id=? AND a.tenant_id=? AND (
                        a.teacher_id=?
                        OR (a.published_at IS NOT NULL AND a.class_id IS NOT NULL AND EXISTS (
                            SELECT 1 FROM t_class_user class_teacher
                            JOIN t_class class_row
                              ON class_row.id=class_teacher.class_id
                             AND class_row.tenant_id=class_teacher.tenant_id
                             AND class_row.deleted=0
                            WHERE class_teacher.class_id=a.class_id
                              AND class_teacher.tenant_id=a.tenant_id
                              AND class_teacher.user_id=?
                              AND class_teacher.status=1
                              AND class_teacher.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER')
                        ))
                    )
                    """, id, tenant, uid, uid);
        } else if (List.of("ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN").contains(role)) {
            rows = db.queryForList("SELECT a.source_file, a.title FROM t_class_paper_assignment a WHERE a.id=? AND a.tenant_id=?", id, tenant);
        } else {
            throw new BusinessException("当前账号无权查看该试卷");
        }
        if (rows.isEmpty()) throw new BusinessException("作业不存在或无权查看");
        String path = java.util.Objects.toString(rows.get(0).get("source_file"), "");
        if (path.isBlank() || path.indexOf('.') < 0) throw new BusinessException("该作业没有原卷文件");
        String title = java.util.Objects.toString(rows.get(0).get("title"), "试卷");
        return new PaperDocument(path, title + path.substring(path.lastIndexOf('.')));
    }

    private static LocalDateTime shanghaiNow() {
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
    }

    /**
     * 查看某份作业的交卷情况（学生、姓名、交卷时间）。教师仅可读本人布置或本班已发布作业；
     * 机构管理员可读本机构全部作业。
     */
    public List<Submission> submissions(long id) {
        Actor staff = staffActor();
        boolean teacher = "TEACHER".equals(roleName());
        String owner = teacher ? """
                 AND (a.teacher_id=?
                      OR (a.published_at IS NOT NULL AND a.class_id IS NOT NULL AND EXISTS (
                          SELECT 1 FROM t_class_user class_teacher
                          JOIN t_class class_row
                            ON class_row.id=class_teacher.class_id
                           AND class_row.tenant_id=class_teacher.tenant_id
                           AND class_row.deleted=0
                          WHERE class_teacher.class_id=a.class_id
                            AND class_teacher.tenant_id=a.tenant_id
                            AND class_teacher.user_id=?
                            AND class_teacher.status=1
                            AND class_teacher.role_type IN ('HEAD_TEACHER','ASSISTANT_TEACHER')
                      )))
                """ : "";
        var args = new java.util.ArrayList<Object>();
        args.add(id); args.add(staff.tenant);
        if (teacher) { args.add(staff.id); args.add(staff.id); }
        return db.query("""
            SELECT s.student_id,s.student_name,
                   DATE_FORMAT(s.submitted_at,'%Y-%m-%d %H:%i:%s'),
                   DATE_FORMAT(s.claimed_at,'%Y-%m-%d %H:%i:%s')
            FROM t_class_paper_submission s
            JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            WHERE a.id=? AND a.tenant_id=?""" + owner + """
            ORDER BY s.student_name,s.student_id
            """, (rs, n) -> new Submission(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                args.toArray());
    }

    /**
     * 学生取自己收到的已发布试卷题目（题干、选项、题型、分值、可打印题图）。
     *
     * <p>返回体已刻意裁剪：不含标准答案，shape 中的 steps 等过程信息也被移除；
     * 试卷未发布给该学生时抛业务异常。</p>
     */
    public List<Question> studentQuestions(long id) {
        Actor student = actor("STUDENT");
        return db.query("""
            SELECT a.draft FROM t_class_paper_submission s JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            WHERE a.id=? AND a.tenant_id=? AND s.student_id=? AND a.published_at IS NOT NULL
            """, (rs, n) -> questions(parse(rs.getString(1))), id, student.tenant, student.id)
            .stream().findFirst().orElseThrow(() -> new BusinessException("试卷不存在或未发布给你"));
    }

    /** 与批改任务登记共用事务，锁定名单行，重复上传只保留第一次提交；未认领不允许提交。 */
    public Heading lockForUpload(long id) {
        Actor student = actor("STUDENT");
        return db.query("""
            SELECT a.title,s.practice_id,a.due_at,JSON_UNQUOTE(JSON_EXTRACT(a.draft, '$.subject')),p.status,s.claimed_at
            FROM t_class_paper_submission s
            JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            LEFT JOIN t_practice p ON p.id=s.practice_id AND p.tenant_id=a.tenant_id AND p.deleted=0
            WHERE a.id=? AND a.tenant_id=? AND s.student_id=? AND a.published_at IS NOT NULL FOR UPDATE
            """, (rs, n) -> {
                Long previous = rs.getObject(2, Long.class);
                if (previous != null && !Integer.valueOf(3).equals(rs.getObject(5, Integer.class)))
                    throw new BusinessException("这份试卷已经提交，可到批改记录查看");
                LocalDateTime due = rs.getObject(3, LocalDateTime.class);
                if (previous == null && due != null && !due.isAfter(shanghaiNow()))
                    throw new BusinessException("已超过练习截止时间");
                if (rs.getObject(6, LocalDateTime.class) == null)
                    throw new BusinessException("请先在作业列表点「认领」再提交");
                return new Heading(rs.getString(1), SubjectRules.schoolSubject(
                        java.util.Objects.toString(rs.getString(4), "JHighSchool_Math")), previous);
            }, id, student.tenant, student.id).stream().findFirst()
                .orElseThrow(() -> new BusinessException("试卷不存在或未发布给你"));
    }

    /**
     * 学生认领作业：记录认领时间，作为「已认领待完成」的监督口径，也是提交的前置条件。
     *
     * @return 认领时间（首次认领的时间；重复调用保持原值）
     */
    @Transactional
    public String claim(long id) {
        Actor student = actor("STUDENT");
        var due = db.query("""
            SELECT a.due_at FROM t_class_paper_submission s
            JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            WHERE a.id=? AND a.tenant_id=? AND s.student_id=? AND a.published_at IS NOT NULL
            """, (rs, n) -> rs.getObject(1, LocalDateTime.class), id, student.tenant, student.id)
            .stream().findFirst().orElseThrow(() -> new BusinessException("作业不存在或未发布给你"));
        if (due != null && !due.isAfter(shanghaiNow())) throw new BusinessException("作业已过截止时间，无法认领");
        db.update("""
            UPDATE t_class_paper_submission SET claimed_at=COALESCE(claimed_at,CURRENT_TIMESTAMP)
            WHERE assignment_id=? AND student_id=?
            """, id, student.id);
        log.info("作业认领 tenantId={}, studentId={}, assignmentId={}", student.tenant, student.id, id);
        return db.queryForObject("""
            SELECT DATE_FORMAT(claimed_at,'%Y-%m-%d %H:%i:%s') FROM t_class_paper_submission
            WHERE assignment_id=? AND student_id=?
            """, String.class, id, student.id);
    }

    /**
     * 回写交卷对应的练习 ID（首次交卷版本，等价于 previousPracticeId = null 的重载）。
     * <p>
     * 副作用：更新 t_class_paper_submission 的 practice_id 与 submitted_at（已有时间不覆盖）；
     * 仅接受原本未交卷的行。
     *
     * @param id         作业 ID
     * @param practiceId 本次交卷生成的练习 ID
     * @throws BusinessException 当前账号不是本机构学生，或该行已被并发更新（影响行数不为 1）
     */
    public void markSubmitted(long id, long practiceId) {
        markSubmitted(id, practiceId, null);
    }

    /**
     * 回写交卷对应的练习 ID，并把条件限定在原值上（practice_id IS NULL 或等于上一次的值）。
     *
     * <p>用于保证同一次交卷只登记一次：影响行数不为 1 说明已被并发更新，抛业务异常让上传流程回滚。
     *
     * @param previousPracticeId 允许被覆盖的旧练习 ID（重跑场景），null 表示只接受未交卷的行
     */
    public void markSubmitted(long id, long practiceId, Long previousPracticeId) {
        Actor student = actor("STUDENT");
        if (db.update("""
            UPDATE t_class_paper_submission SET practice_id=?, submitted_at=COALESCE(submitted_at,CURRENT_TIMESTAMP)
            WHERE assignment_id=? AND student_id=? AND practice_id <=> ?
            """, practiceId, id, student.id, previousPracticeId) != 1) throw new BusinessException("交卷状态更新失败");
        notifyTeacherOnSubmit(id, student);
        log.info("班级试卷交卷 tenantId={}, studentId={}, assignmentId={}, practiceId={}",
                student.tenant, student.id, id, practiceId);
    }

    /**
     * 学生交卷后提醒这份作业的责任老师：写一条只对该老师可见的站内通知。
     * 通知失败不影响交卷结果（交卷已在上方事务内完成，通知只是提醒）。
     */
    private void notifyTeacherOnSubmit(long assignmentId, Actor student) {
        try {
            var heading = db.query("""
                SELECT a.title, a.teacher_id, u.user_name, u.role FROM t_class_paper_assignment a
                JOIN t_user u ON u.id=? WHERE a.id=? AND a.tenant_id=?
                """, (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4)},
                    student.id, assignmentId, student.tenant)
                .stream().findFirst().orElse(null);
            if (heading == null) return;
            // 责任老师是教师时按 TEACHER 受众；管理员代发作业时按其管理员受众，避免教师收到与自己无关的提醒。
            // 跳转链接随受众走：教师去「智能组卷 → 我的试卷」，管理员去「批改记录」（管理员页面不渲染我的试卷）。
            boolean teacher = "TEACHER".equals(heading[3]);
            long noticeId = new SimpleJdbcInsert(db).withTableName("t_system_notice")
                    .usingColumns("scope_id", "audience", "title", "body", "link_url").usingGeneratedKeyColumns("id")
                    .executeAndReturnKey(Map.of("scope_id", student.tenant, "audience", teacher ? "TEACHER" : "ADMIN",
                            "title", cut("作业已提交：" + heading[0], 100),
                            "body", "「" + heading[2] + "」提交了作业「" + heading[0] + (teacher
                                    ? "」，可到「智能组卷 → 我的试卷」查看交卷名单与批改结果。"
                                    : "」，可到「试卷批改 → 智能批改与记录」查看批改结果。"),
                            "link_url", teacher ? "/exam/assembly" : "/exam/record")).longValue();
            db.update("INSERT INTO t_system_notice_staff_target(notice_id,user_id) VALUES (?,?)",
                    noticeId, (Long) heading[1]);
        } catch (Exception error) {
            log.warn("交卷提醒通知写入失败 assignmentId={}, studentId={}", assignmentId, student.id, error);
        }
    }

    /**
     * 解析草稿 JSON，失败时抛 IllegalStateException（属于数据损坏，不转成业务异常）。
     */
    JsonNode parse(String raw) {
        try {
            return json.readTree(raw);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("无法读取组卷草稿", e);
        }
    }

    /** 学生只接收题干、选项、题型、分值和安全的题图结构。 */
    private List<Question> questions(JsonNode state) {
        JsonNode rows = state.path("blueprint").path("rows");
        JsonNode items = state.path("blueprint").path("items");
        if (!rows.isArray() || !items.isArray() || rows.isEmpty() || rows.size() > 100 || rows.size() != items.size()) {
            throw new BusinessException("请生成完整试卷，补齐题位后再发布");
        }
        List<Question> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            JsonNode item = items.get(i);
            JsonNode exercise = item.path("exercise");
            String type = row.path("type").asText();
            double score = row.path("score").asDouble();
            String stem = exercise.path("stem").asText();
            if (row.path("id").asInt() != i + 1 || item.path("id").asInt() != i + 1
                    || stem.isBlank()
                    || !List.of("选择题", "填空题", "判断题", "计算题", "解答题", "作文题").contains(type)
                    || score <= 0 || score > 1000) {
                throw new BusinessException("试卷有无效题位，请补齐题干和分值后再发布");
            }
            List<String> choices = new ArrayList<>();
            exercise.path("choices").forEach(choice -> choices.add(choice.asText()));
            if ("选择题".equals(type) && (choices.size() < 2 || choices.size() > 7 || choices.stream().anyMatch(String::isBlank))) {
                throw new BusinessException("选择题需要 2–7 个有效选项");
            }
            JsonNode shape = exercise.get("shape");
            if (shape instanceof com.fasterxml.jackson.databind.node.ObjectNode geometry) {
                var printable = geometry.deepCopy();
                printable.remove("steps");
                shape = printable;
            }
            result.add(new Question(i + 1, type, score, stem, choices, shape, exercise.get("figure"),
                    exercise.path("group").asText(""), exercise.path("material").asText("")));
        }
        return result;
    }
}
