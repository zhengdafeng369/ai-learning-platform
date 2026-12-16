package com.ai.learning.modules.practice.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * 学习历史与错题集的只读查询服务：练习统计报告、知识点掌握度汇总、错题明细（含筛选与分页）。
 *
 * <p>公共 SQL 片段：{@code SCOPE} / {@code ANSWERS} / {@code MISTAKE} / {@code STILL_MISTAKE} 是「练习归属」、
 * 「作答关联」与「判错口径」的唯一来源，被 PracticeReview、MistakeReviewService、MistakeReconcileService、
 * ClassPaperAssignments 直接拼接复用 —— 修改这些片段会同时影响错题集、复习任务与班级报告的口径，
 * 必须整体评估后再改。</p>
 *
 * <p>隔离约束：所有查询都以 tenant_id + student_code（兼容历史 user_id/user_no 关系）限定范围，
 * 且只统计 finish_time 非空的已完成练习；本类不写库、不做权限判断，调用方需先用 PracticeAccess 判权。</p>
 */
@Service
@RequiredArgsConstructor
public class LearningHistory {
    private final JdbcTemplate db;
    private final GradingFields fields;

    public record Mastery(String subject, String name, int value, int evidence) {}
    public record RecentPaper(String id, String title, String subject, java.math.BigDecimal score,
                              java.math.BigDecimal totalScore, LocalDateTime time) {}
    public record Report(int papers, int graded, int correct, List<Mastery> mastery, List<RecentPaper> recent) {}
    public record Mistake(String practiceId, String title, String subject, String questionId, String questionNo,
                          String studentName,
                          String content, String studentAnswer, String standardAnswer, String errorReason,
                          LocalDateTime time, Integer type, BigDecimal score, BigDecimal obtainScore,
                          boolean hasCrop, int figureCount, String knowledgePoint,
                          List<KnowledgeAssessment> knowledgePoints, List<String> solutionSteps, String feedback) {}
    public record MistakeFilters(String title, Integer type, String knowledgePoint, LocalDate from, LocalDate to, Long practiceId, Long questionId, List<String> subjectCodes) {}
    public record Mistakes(long total, List<Mistake> records) {}
    private record PointKey(String subject, String name) {}

    static final String SCOPE = """
            p.tenant_id <=> ? AND (p.student_code = ? OR (p.user_id = ? AND EXISTS (
                SELECT 1 FROM t_user owner WHERE owner.id = p.user_id AND owner.user_no = p.student_code)))
              AND COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
            """;
    private static final String ANSWER_JOINS = """
            FROM t_practice p
            JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
            JOIN t_question q ON q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0
            """;
    static final String ANSWERS = ANSWER_JOINS + " WHERE ";

    public static final String MISTAKE = """
            (a.grade_status = 'blank' OR (a.is_correct = 0
              AND COALESCE(a.grade_status,'') <> 'ungraded'
              AND COALESCE(a.error_reason,'') NOT IN ('未识别到完整有效作答','未作答')
              AND COALESCE(TRIM(a.student_answer),'') NOT IN ('','未作答')))
            """;

    /**
     * 这条错题当前是否仍然判错：后台对账只增不删，人工改判或重批后不再算错题的条目会留在
     * t_mistake_item 里作历史，周计划与期末清单用它排除。判错口径复用 {@link #MISTAKE}，
     * 与错题集派生查询一致；排除空卷的写法也与 {@link #mistakes} 相同。
     * 使用时外层需以 m 别名引用 t_mistake_item，并用 m.student_id、m.question_id 关联。
     */
    public static final String STILL_MISTAKE = """
            EXISTS (
                SELECT 1 FROM t_practice ap
                JOIN t_student_answer a ON a.exam_activity_id = ap.id AND a.student_code = ap.student_code
                JOIN t_question aq ON aq.id = a.question_id AND aq.exam_activity_id = ap.id AND aq.deleted = 0
                WHERE COALESCE(ap.deleted,0) = 0 AND ap.finish_time IS NOT NULL
                  AND a.question_id = m.question_id
                  AND COALESCE(a.grade_status,'') <> 'blank'
                  AND (ap.student_code = CAST(m.student_id AS CHAR) OR (ap.user_id = m.student_id AND EXISTS (
                      SELECT 1 FROM t_user owner WHERE owner.id = ap.user_id AND owner.user_no = ap.student_code)))
                  AND
                  """ + MISTAKE + ")\n";

    /**
     * 生成学生（或机构/平台范围）的练习统计报告：练习份数、已判分与判对题数、知识点掌握度、最近试卷。
     * <p>
     * 只读，不写库、不做权限判断（调用方需先用 PracticeAccess 判权）。统计口径复用 {@link #ANSWERS} + {@link #SCOPE}，
     * 只计 finish_time 非空的已完成练习；掌握度按知识点「熟练/基本/部分/未掌握」折算 0–100 后取平均，
     * 无法识别的等级不计入；最近试卷最多 12 条。
     *
     * @param tenant  机构 ID，可为 null（平台视角下为匹配 NULL 的机构）
     * @param student 学生 ID（同时用于 student_code 与 user_id 两种历史归属口径）
     * @return 报告；无数据时各计数为 0、列表为空
     */
    public Report report(Long tenant, Long student) {
        var scores = new HashMap<PointKey, int[]>();
        int[] counts = new int[2];
        db.query("SELECT p.subject, a.is_correct, a.knowledge_points " + ANSWERS + SCOPE, rs -> {
            var correct = rs.getObject("is_correct");
            if (correct != null) {
                counts[0]++;
                if (rs.getBoolean("is_correct")) counts[1]++;
            }
            for (var point : fields.points(rs.getString("knowledge_points"))) {
                int score = switch (point.masteryLevel()) {
                    case "熟练掌握" -> 100;
                    case "基本掌握" -> 75;
                    case "部分掌握" -> 50;
                    case "未掌握" -> 0;
                    default -> -1;
                };
                if (score < 0) continue;
                var stat = scores.computeIfAbsent(new PointKey(rs.getString("subject"), point.name()), k -> new int[2]);
                stat[0] += score;
                stat[1]++;
            }
        }, tenant, student.toString(), student);
        Integer papers = db.queryForObject("SELECT COUNT(*) FROM t_practice p WHERE " + SCOPE,
                Integer.class, tenant, student.toString(), student);
        var mastery = scores.entrySet().stream().map(entry -> new Mastery(entry.getKey().subject(),
                        entry.getKey().name(), Math.round((float) entry.getValue()[0] / entry.getValue()[1]),
                        entry.getValue()[1]))
                .sorted(Comparator.comparingInt(Mastery::value).thenComparing(Mastery::subject)
                        .thenComparing(Mastery::name)).toList();
        var recent = db.query("SELECT id, title, subject, student_score, total_score, create_time FROM t_practice p WHERE "
                        + SCOPE + " ORDER BY create_time DESC, id DESC LIMIT 12",
                (rs, row) -> new RecentPaper(rs.getString("id"), rs.getString("title"), rs.getString("subject"),
                        rs.getBigDecimal("student_score"), rs.getBigDecimal("total_score"),
                        rs.getObject("create_time", LocalDateTime.class)), tenant, student.toString(), student);
        return new Report(papers == null ? 0 : papers, counts[0], counts[1], mastery, recent);
    }

    /**
     * 错题集分页查询：按判错口径 {@link #MISTAKE} 取错题明细，支持学科、试卷、题目、标题、题型、知识点与日期过滤。
     * <p>
     * 只读，不写库。判错口径与作业分析/复习任务一致，但此处额外排除空白作答（「未做」不算错题），
     * 该处差异是刻意为之，修改前需同步评估错题集与复习排期的展示口径。
     *
     * @param tenant           机构 ID，平台总览时忽略
     * @param student          学生 ID，为 null 时按机构维度统计
     * @param platformOverview 平台总览，true 时不限制机构
     * @param page             页码，从 1 开始
     * @param size             每页条数
     * @param filters          过滤条件（标题子串、题型、知识点关键字、完成日期区间、试卷/题目 ID、学科编码）
     * @return 总条数与当前页错题明细；缺少必要范围（非平台总览且学生与机构都为空）时返回空结果
     */
    public Mistakes mistakes(Long tenant, Long student, boolean platformOverview, int page, int size, MistakeFilters filters) {
        if (!platformOverview && student == null && (tenant == null || tenant <= 0)) {
            return new Mistakes(0, List.of());
        }
        StringBuilder where = new StringBuilder(ANSWER_JOINS).append("""
                LEFT JOIN t_knowledge_point kp ON kp.id = q.knowledge_point_id
                LEFT JOIN t_user enrolled ON enrolled.id = CAST(p.student_code AS UNSIGNED)
                    AND CAST(enrolled.id AS CHAR) = p.student_code AND enrolled.tenant_id <=> p.tenant_id
                    AND enrolled.role = 'STUDENT' AND enrolled.deleted = 0
                LEFT JOIN t_user legacy ON enrolled.id IS NULL AND legacy.id = p.user_id
                    AND legacy.user_no = p.student_code AND legacy.tenant_id <=> p.tenant_id
                    AND legacy.role = 'STUDENT' AND legacy.deleted = 0
                LEFT JOIN t_user owner ON owner.id = p.user_id AND owner.tenant_id <=> p.tenant_id
                    AND (CAST(owner.id AS CHAR) = p.student_code OR owner.user_no = p.student_code)
                    AND owner.deleted = 0
                WHERE
                """);
        var params = new ArrayList<Object>();
        if (platformOverview) {
            where.append("COALESCE(p.deleted,0)=0 AND p.finish_time IS NOT NULL");
        } else if (student == null) {
            params.add(tenant);
            where.append("""
                    p.tenant_id = ? AND COALESCE(enrolled.id, legacy.id) IS NOT NULL
                       AND COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
                    """);
        } else {
            params.add(tenant);
            where.append(SCOPE);
            params.add(student.toString());
            params.add(student);
        }
        where.append(" AND ").append(MISTAKE);
        // 空卷不进错题集：MISTAKE 把空白作答也算错题，那是为了让作业与复习能发现未做项，
        // 但错题集要展示「做错并订正」，空白题混进来会干扰判断，因此这里单独排除。
        // 只作用于错题集，不改变作业分析与复习任务的既有口径。
        where.append(" AND COALESCE(a.grade_status,'') <> 'blank'");
        if (!filters.subjectCodes().isEmpty()) {
            where.append(" AND p.subject IN (")
                    .append(String.join(",", java.util.Collections.nCopies(filters.subjectCodes().size(), "?"))).append(")");
            params.addAll(filters.subjectCodes());
        }
        if (filters.practiceId() != null) {
            where.append(" AND p.id = ?");
            params.add(filters.practiceId());
        }
        if (filters.questionId() != null) {
            where.append(" AND q.id = ?");
            params.add(filters.questionId());
        }
        if (filters.title() != null && !filters.title().isBlank()) {
            where.append(" AND LOCATE(?, p.title) > 0");
            params.add(filters.title().strip());
        }
        if (filters.type() != null) {
            where.append(" AND q.type = ?");
            params.add(filters.type());
        }
        if (filters.knowledgePoint() != null && !filters.knowledgePoint().isBlank()) {
            where.append("""
                     AND (LOCATE(?, kp.name) > 0 OR EXISTS (
                         SELECT 1 FROM JSON_TABLE(
                             CASE WHEN JSON_VALID(a.knowledge_points) THEN a.knowledge_points ELSE '[]' END,
                             '$[*]' COLUMNS (
                                 point_name VARCHAR(512) PATH '$.name',
                                 legacy_name VARCHAR(512) PATH '$' NULL ON ERROR
                             )
                         ) AS points
                         WHERE LOCATE(?, COALESCE(points.point_name, points.legacy_name)) > 0
                     ))
                    """);
            String keyword = filters.knowledgePoint().strip();
            params.add(keyword);
            params.add(keyword);
        }
        if (filters.from() != null) {
            where.append(" AND p.finish_time >= ?");
            params.add(filters.from().atStartOfDay());
        }
        if (filters.to() != null) {
            where.append(" AND p.finish_time < ?");
            params.add(filters.to().plusDays(1).atStartOfDay());
        }
        Long total = db.queryForObject("SELECT COUNT(*) " + where, Long.class, params.toArray());
        params.add(size);
        params.add((page - 1L) * size);
        var rows = db.query("""
                SELECT p.id AS pid, p.title, p.subject, p.finish_time, q.id AS qid, q.question_no,
                       q.content, q.answer, q.type, q.score, q.crop_path, q.figure_paths,
                       COALESCE(enrolled.user_name, legacy.user_name, owner.user_name) AS student_name,
                       kp.name AS knowledge_point, a.student_answer, a.error_reason,
                       a.obtain_score, a.knowledge_points, a.solution_steps, a.feedback
                """ + where + " ORDER BY p.finish_time DESC, p.id DESC, q.question_no, q.id LIMIT ? OFFSET ?",
                (rs, n) -> {
                    String cropPath = rs.getString("crop_path");
                    return new Mistake(rs.getString("pid"), rs.getString("title"), rs.getString("subject"),
                            rs.getString("qid"), rs.getString("question_no"), rs.getString("student_name"), rs.getString("content"),
                            rs.getString("student_answer"), rs.getString("answer"), rs.getString("error_reason"),
                            rs.getObject("finish_time", LocalDateTime.class), rs.getObject("type", Integer.class),
                            rs.getBigDecimal("score"), rs.getBigDecimal("obtain_score"),
                            cropPath != null && !cropPath.isBlank(), fields.steps(rs.getString("figure_paths")).size(),
                            rs.getString("knowledge_point"), fields.points(rs.getString("knowledge_points")),
                            fields.steps(rs.getString("solution_steps")), rs.getString("feedback"));
                }, params.toArray());
        return new Mistakes(total == null ? 0 : total, rows);
    }
}
