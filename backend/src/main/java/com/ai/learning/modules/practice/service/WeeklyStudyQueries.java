package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 学情报告的取数层：只负责 SQL 与结果集映射，不承担任何统计口径。
 *
 * <p>从 {@link WeeklyStudyReport} 拆出，目的有两个：一是让「查什么」与「怎么算」分离，
 * 二是让统计层可以在纯内存数据上做单元测试。所有查询都以
 * {@link LearningHistory#SCOPE} 作为学生归属口径，保证与错题集、学习历史口径一致。</p>
 *
 * <p>线程安全：本类无可变状态，{@link JdbcTemplate} 本身线程安全，可作为单例复用。</p>
 */
class WeeklyStudyQueries {

    private final JdbcTemplate db;
    private final GradingFields fields;

    WeeklyStudyQueries(JdbcTemplate db, GradingFields fields) {
        this.db = db;
        this.fields = fields;
    }

    /**
     * 该学生历史上有过练习记录的学科编码，按学科编码升序。
     *
     * @param tenant  租户 ID，可为 null（平台级账号）
     * @param student 学生 ID
     * @return 学科编码列表，学生无任何练习时返回空列表
     */
    List<String> subjects(Long tenant, Long student) {
        return db.queryForList("SELECT DISTINCT p.subject FROM t_practice p WHERE " + LearningHistory.SCOPE
                + " AND p.subject IS NOT NULL ORDER BY p.subject", String.class, tenant, student.toString(), student);
    }

    /**
     * 读取统计区间内的全部作答行，并做「同卷同题只保留最新一次作答」的归一。
     *
     * <p>归一必须发生在统计之前：同一道题可能因重批、人工改判产生多条记录，
     * 直接计数会重复计入正确率。</p>
     *
     * @param tenant   租户 ID
     * @param student  学生 ID
     * @param end      统计截止日（含），查询上界取次日零点
     * @param selected 学科编码，null 表示全科
     * @return 按「试卷 + 题目」去重后的作答行，按作答时间倒序
     */
    List<WeeklyStudyReport.Answer> answers(Long tenant, Long student, LocalDate end, String selected) {
        var answerRows = db.query("""
                SELECT p.id AS pid, p.title, p.subject, COALESCE(p.exam_time, p.finish_time) AS study_time, q.id AS qid, q.question_no,
                       q.difficulty, q.cognitive_complexity, q.content, a.error_reason, sw.source_practice_id, sw.source_question_id,
                       kp.name AS point_name, a.is_correct, a.grade_status, a.error_type, a.knowledge_points, a.student_answer
                """ + LearningHistory.ANSWERS.replace(" WHERE ", """
                  LEFT JOIN t_similar_written_review sw ON sw.graded_practice_id = p.id
                  LEFT JOIN t_knowledge_point kp ON kp.id = q.knowledge_point_id AND kp.deleted = 0
                  WHERE
                """) + LearningHistory.SCOPE + """
                  AND COALESCE(p.exam_time, p.finish_time) < ? AND (? IS NULL OR p.subject = ?)
                  ORDER BY COALESCE(p.exam_time, p.finish_time) DESC, p.id DESC, q.question_no, q.id, a.update_time DESC, a.id DESC
                """, (rs, row) -> {
            var knowledge = fields.points(rs.getString("knowledge_points"));
            String fallback = rs.getString("point_name");
            if (knowledge.isEmpty() && fallback != null && !fallback.isBlank()) {
                knowledge = List.of(new KnowledgeAssessment(fallback, "", ""));
            }
            String status = rs.getString("grade_status");
            String answer = rs.getString("student_answer");
            String reason = rs.getString("error_reason");
            if ("未识别到完整有效作答".equals(reason)) status = "ungraded";
            // A legacy wrong row with no recorded answer cannot prove a true blank.
            if (status == null || "wrong".equals(status)) {
                if (answer == null || answer.isBlank() || "未作答".equals(answer.strip())) status = "ungraded";
            }
            return new WeeklyStudyReport.Answer(new WeeklyStudyReport.Evidence(rs.getString("pid"), rs.getString("qid"),
                    rs.getString("question_no"), rs.getString("title"), rs.getString("content"), rs.getString("error_reason")),
                    rs.getString("subject"), rs.getObject("study_time", LocalDateTime.class),
                    rs.getObject("is_correct", Boolean.class), status,
                    rs.getObject("error_type", Integer.class), rs.getObject("difficulty", Integer.class),
                    rs.getObject("cognitive_complexity", Integer.class),
                    rs.getString("source_practice_id"), rs.getString("source_question_id"), knowledge,
                    fields.pointEvidence(rs.getString("knowledge_points")));
        }, tenant, student.toString(), student, end.plusDays(1).atStartOfDay(), selected, selected);
        // 同一试卷同一题只保留最新一条，避免重批或人工改判造成的重复计数。
        var currentVersions = new java.util.LinkedHashMap<List<String>, WeeklyStudyReport.Answer>();
        for (var answer : answerRows) {
            currentVersions.putIfAbsent(List.of(answer.evidence().practiceId(), answer.evidence().questionId()), answer);
        }
        return List.copyOf(currentVersions.values());
    }

    /**
     * 读取统计区间内学生提交过的试卷（含上一期区间，用于计算试卷数）。
     *
     * @param tenant   租户 ID
     * @param student  学生 ID
     * @param previous 查询起始日（含）
     * @param end      统计截止日（含）
     * @param selected 学科编码，null 表示全科
     */
    List<WeeklyStudyReport.Paper> papers(Long tenant, Long student, LocalDate previous, LocalDate end, String selected) {
        return db.query("SELECT p.id, p.title, COALESCE(p.exam_time, p.finish_time) AS study_time FROM t_practice p WHERE "
                + LearningHistory.SCOPE + """
                AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ? AND (? IS NULL OR p.subject = ?)
                ORDER BY COALESCE(p.exam_time, p.finish_time) DESC, p.id DESC
                """, (rs, row) -> new WeeklyStudyReport.Paper(rs.getString("id"), rs.getString("title"),
                rs.getObject("study_time", LocalDateTime.class)), tenant, student.toString(), student,
                previous.atStartOfDay(), end.plusDays(1).atStartOfDay(), selected, selected);
    }

    /**
     * 复习活动计数：区间内复习次数与其中变式练习次数。
     *
     * @return 无复习记录时返回 0/0，不返回 null
     */
    WeeklyStudyReport.ReviewActivity reviewActivity(Long tenant, Long student, LocalDate week, LocalDate end, String subject) {
        return db.queryForObject("""
                SELECT COUNT(*), COUNT(r.variant) FROM t_study_review_attempt r
                JOIN t_practice p ON p.id=r.practice_id AND p.tenant_id <=> r.tenant_id AND p.deleted=0
                WHERE r.tenant_id <=> ? AND r.student_id=? AND r.review_day BETWEEN ? AND ?
                    AND (? IS NULL OR p.subject=?)
                """, (rs, row) -> new WeeklyStudyReport.ReviewActivity(rs.getLong(1), rs.getLong(2)),
                tenant, student, week, end, subject, subject);
    }

    /**
     * 复习流水：区间内每次复习的题目证据，供前端「复习记录」区块展示。
     *
     * <p>知识点主键沿用 {@code subject + \u001f + pointName} 的约定，与掌握度区块的 key 一致。</p>
     */
    List<WeeklyStudyReport.ReviewEvidence> reviewEvidence(Long tenant, Long student, LocalDate from, LocalDate to, String subject) {
        return db.query("""
                SELECT r.reviewed_at, r.correct, r.variant IS NOT NULL AS variant_attempt,
                       JSON_UNQUOTE(JSON_EXTRACT(r.topic, '$[1]')) AS point_name,
                       p.subject, p.title, p.id AS pid, q.id AS qid, q.question_no
                FROM t_study_review_attempt r
                JOIN t_practice p ON p.id=r.practice_id AND p.tenant_id <=> r.tenant_id AND p.deleted=0
                JOIN t_question q ON q.id=r.question_id AND q.exam_activity_id=p.id AND q.deleted=0
                WHERE r.tenant_id <=> ? AND r.student_id=? AND r.review_day BETWEEN ? AND ?
                    AND (? IS NULL OR p.subject=?)
                ORDER BY r.reviewed_at, r.id
                """, (rs, row) -> new WeeklyStudyReport.ReviewEvidence(rs.getString("subject") + "\u001f" + rs.getString("point_name"),
                rs.getObject("reviewed_at", LocalDateTime.class), rs.getBoolean("correct"), rs.getBoolean("variant_attempt"),
                new WeeklyStudyReport.Evidence(rs.getString("pid"), rs.getString("qid"), rs.getString("question_no"),
                        rs.getString("title"), null, null)),
                tenant, student, from, to, subject, subject);
    }

    /**
     * 同班同周期的整班聚合，用于计算班均基线。
     *
     * <p>一条语句完成成员、期间作答与去重：题级口径必须与本报告主体一致，
     * 否则「学生正确率 vs 班均」不具备可比性。</p>
     *
     * @return {@code {参与统计人数, 已批改题数, 正确题数, 未作答题数}}；学生无班级或样本不足时返回 null
     */
    int[] classTotals(Long tenant, Long student, LocalDate from, LocalDate to, String subject) {
        Long classId = db.query("""
                SELECT c.id FROM t_class_user m
                JOIN t_class c ON c.id = m.class_id AND c.tenant_id = m.tenant_id AND c.deleted = 0
                WHERE m.user_id = ? AND m.tenant_id <=> ? AND m.role_type = 'STUDENT' AND m.status = 1
                ORDER BY m.join_time DESC, m.id DESC LIMIT 1
                """, (rs, row) -> rs.getLong(1), student, tenant).stream().findFirst().orElse(null);
        if (classId == null) return null;
        // 一条语句完成整班聚合：成员、期间作答和去重都在上；题级口径与上方答案归一一致。
        int[] totals = db.query("""
                WITH members AS (
                    SELECT DISTINCT m.user_id AS uid FROM t_class_user m
                    WHERE m.class_id = ? AND m.tenant_id <=> ? AND m.role_type = 'STUDENT' AND m.status = 1
                        AND m.user_id IS NOT NULL
                ), answers AS (
                    SELECT m.uid, p.id AS pid, a.question_id, a.is_correct,
                           CASE
                               WHEN COALESCE(a.error_reason,'') = '未识别到完整有效作答' THEN 'ungraded'
                               WHEN (a.grade_status IS NULL OR a.grade_status = 'wrong')
                                   AND TRIM(COALESCE(a.student_answer,'')) IN ('', '未作答') THEN 'ungraded'
                               ELSE a.grade_status
                           END AS status,
                           ROW_NUMBER() OVER (PARTITION BY m.uid, p.id, a.question_id
                               ORDER BY a.update_time DESC, a.id DESC) AS rn
                    FROM members m
                    JOIN t_practice p ON p.tenant_id <=> ?
                        AND (p.student_code = CAST(m.uid AS CHAR) OR (p.user_id = m.uid AND EXISTS (
                            SELECT 1 FROM t_user owner WHERE owner.id = p.user_id AND owner.user_no = p.student_code)))
                        AND COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
                        AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ?
                        AND (? IS NULL OR p.subject = ?)
                    JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
                    JOIN t_question q ON q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0
                ), latest AS (
                    SELECT * FROM answers WHERE rn = 1
                ), valid AS (
                    SELECT uid, is_correct,
                           CASE WHEN is_correct IS NOT NULL AND COALESCE(status,'') NOT IN ('blank','ungraded')
                               THEN 1 ELSE 0 END AS graded,
                           CASE WHEN COALESCE(status,'') = 'blank' THEN 1 ELSE 0 END AS blank
                    FROM latest
                )
                SELECT COUNT(DISTINCT CASE WHEN graded = 1 OR blank = 1 THEN uid END),
                       COALESCE(SUM(graded),0),
                       COALESCE(SUM(CASE WHEN graded = 1 AND is_correct = 1 THEN 1 ELSE 0 END),0),
                       COALESCE(SUM(blank),0)
                FROM valid
                """, (rs, row) -> new int[]{rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)},
                classId, tenant, tenant, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), subject, subject)
                .stream().findFirst().orElse(null);
        if (totals == null || totals[0] < WeeklyStudyReport.MIN_CLASS_STUDENTS || totals[1] + totals[3] == 0) return null;
        return totals;
    }
}
