package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * 错题「复习任务」的间隔重复逻辑：从已完成练习的错题派生出待复习任务，按连续正确次数（streak）
 * 推进复习间隔，并把每次巩固作答记成流水。
 *
 * <p>状态机：streak 从 0 开始，答对一次 +1，答错清零；streak 达到 3 视为已掌握（next_review 置空），
 * 否则下次复习日为「今天 +1 天」，streak 为 1 之后改为「今天 +3 天」（答对且 streak ≥ 2 时置空）。
 * 只有「到期（next_review 为空或 ≤ 今天）」的任务可提交，重复提交会因条件更新影响行数不为 1 而失败。</p>
 *
 * <p>隔离与角色：所有接口仅限学生本人（STUDENT 角色），SQL 同时按租户 + 学生过滤；
 * 提交前会重新校验该题确实属于本人的错题集，防止构造 ID 越权。时区固定 Asia/Shanghai。</p>
 */
@Service
@RequiredArgsConstructor
public class PracticeReview {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String WRONG_ANSWERS = LearningHistory.ANSWERS + LearningHistory.SCOPE
            + " AND " + LearningHistory.MISTAKE + " AND p.status = 2";
    private static final String TASKS = """
            FROM (SELECT DISTINCT p.id AS practice_id, q.id AS question_id, p.title, p.subject, q.question_no
            """ + WRONG_ANSWERS + """
            ) task LEFT JOIN t_practice_review r ON r.user_id = ?
                AND r.practice_id = task.practice_id AND r.question_id = task.question_id
            """;
    private final JdbcTemplate db;
    private final GradingFields fields;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    public record Task(String practiceId, String questionId, String questionNo, String title, String subject,
                       int attempts, int streak, LocalDate lastReviewed, LocalDate nextReview) {}
    public record Tasks(long total, List<Task> records) {}
    public record Check(Boolean remembered, Integer attempts) {}

    /**
     * 分页取复习任务（每页固定 10 条）。
     *
     * @param status due 到期未复习 / later 已安排在未来 / mastered 已掌握；其它取值抛业务异常
     * @param page   页码，从 1 开始（小于 1 按 1 处理）
     * @return 总数与当页任务；无复习记录的历史错题按 streak = 0 计入 due
     */
    public Tasks list(PracticeAccess.Account account, String status, int page) {
        requireStudent(account);
        var today = LocalDate.now(ZONE);
        String filter = switch (status) {
            case "due" -> " WHERE COALESCE(r.streak, 0) < 3 AND (r.next_review IS NULL OR r.next_review <= ?)";
            case "later" -> " WHERE r.streak < 3 AND r.next_review > ?";
            case "mastered" -> " WHERE r.streak >= 3";
            default -> throw new BusinessException("复习任务状态无效");
        };
        var params = new java.util.ArrayList<Object>();
        params.add(account.tenant());
        params.add(account.user().toString());
        params.add(account.user());
        params.add(account.user());
        if (!"mastered".equals(status)) params.add(today);
        long count = db.queryForObject("SELECT COUNT(*) " + TASKS + filter, Long.class, params.toArray());
        params.add((Math.max(1, page) - 1L) * 10);
        var tasks = db.query("""
                SELECT task.*, COALESCE(r.attempts, 0) AS attempts, COALESCE(r.streak, 0) AS streak,
                    r.last_reviewed, r.next_review
                """ + TASKS + filter + """
                 ORDER BY r.next_review, task.practice_id DESC, task.question_id
                 LIMIT 10 OFFSET ?
                """, (rs, n) -> new Task(rs.getString("practice_id"), rs.getString("question_id"),
                rs.getString("question_no"), rs.getString("title"), rs.getString("subject"),
                rs.getInt("attempts"), rs.getInt("streak"), rs.getObject("last_reviewed", LocalDate.class),
                rs.getObject("next_review", LocalDate.class)), params.toArray());
        return new Tasks(count, tasks);
    }

    /**
     * 提交一次复习结果并推进间隔。
     *
     * <p>并发控制：更新条件里带上调用方传回的 attempts（乐观锁）与「已到期」判断，
     * 影响行数不为 1 时抛「任务已更新或尚未到期，请刷新列表」，因此前端必须回传最新的 attempts。
     * 副作用：写/更新 t_practice_review 一行，不改动错题本身。</p>
     *
     * @param check remembered 是否正确记住（必填）；attempts 为当前已尝试次数（必填，≥0）
     * @throws BusinessException 结果缺失、任务不存在/越权、或并发冲突
     */
    @Transactional
    public void submit(PracticeAccess.Account account, long practiceId, long questionId, Check check) {
        requireStudent(account);
        if (check.remembered() == null || check.attempts() == null || check.attempts() < 0) {
            throw new BusinessException("请选择复习结果");
        }
        if (db.queryForObject("SELECT COUNT(*) " + WRONG_ANSWERS + " AND p.id = ? AND q.id = ?",
                Long.class, account.tenant(), account.user().toString(), account.user(), practiceId, questionId) == 0) {
            throw new BusinessException("复习任务不存在或不可访问");
        }
        db.update("""
                INSERT INTO t_practice_review (user_id, practice_id, question_id) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE attempts = attempts
                """, account.user(), practiceId, questionId);
        var today = LocalDate.now(ZONE);
        int updated = db.update("""
                UPDATE t_practice_review
                SET next_review = CASE WHEN ? AND streak >= 2 THEN NULL
                    WHEN ? AND streak = 1 THEN ? ELSE ? END,
                    streak = CASE WHEN ? THEN streak + 1 ELSE 0 END,
                    attempts = attempts + 1, last_reviewed = ?
                WHERE user_id = ? AND practice_id = ? AND question_id = ?
                    AND attempts = ? AND streak < 3 AND (next_review IS NULL OR next_review <= ?)
                """, check.remembered(), check.remembered(), today.plusDays(3), today.plusDays(1),
                check.remembered(), today, account.user(), practiceId, questionId, check.attempts(), today);
        if (updated != 1) throw new BusinessException("任务已更新或尚未到期，请刷新列表");
    }

    public record StudyAttempt(String at, LocalDate date, boolean correct, String variant, String answer) {}
    public record StudyCheck(String topic, Long practiceId, Long questionId, Boolean correct, String variant, String answer) {}

    /**
     * 取该学生的巩固作答流水，按「学科 + 知识点」的 topic 分组，组内按作答时间升序。
     * 仅学生本人可调用。
     */
    public java.util.Map<String, List<StudyAttempt>> studyProgress(PracticeAccess.Account account) {
        requireStudent(account);
        var result = new java.util.LinkedHashMap<String, List<StudyAttempt>>();
        db.query("""
                SELECT topic, reviewed_at, review_day, correct, variant, answer
                FROM t_study_review_attempt WHERE student_id=? AND tenant_id <=> ? ORDER BY reviewed_at,id
                """, rs -> {
            result.computeIfAbsent(rs.getString("topic"), ignored -> new java.util.ArrayList<>()).add(attempt(rs));
        }, account.user(), account.tenant());
        return result;
    }

    /**
     * 记录一次巩固作答（同一学生 + 同一题目 + 同一知识点 + 同一自然日只保留一条）。
     *
     * <p>校验：topic 必须是 [学科, 知识点] 的 JSON 数组，且该知识点需命中该题的主考点或标注知识点，
     * 题目还必须属于本人的错题集，否则抛业务异常（防止任意构造复习记录刷数据）。
     * 落库使用 topic_hash 唯一键去重，重复提交不报错、也不覆盖原记录。</p>
     *
     * @return 当天该 topic 的最终记录（重复提交时返回已有那条）
     */
    @Transactional
    public StudyAttempt saveStudyAttempt(PracticeAccess.Account account, StudyCheck check) {
        requireStudent(account);
        if (check == null || check.topic() == null || check.topic().length() > 700 ||
                check.practiceId() == null || check.questionId() == null || check.correct() == null ||
                (check.variant() != null && (check.variant().isBlank() || check.variant().length() > 500)) ||
                (check.answer() != null && check.answer().length() > 500)) {
            throw new BusinessException("复习记录不完整");
        }
        String topic;
        try {
            var data = json.readTree(check.topic());
            if (data == null || !data.isArray() || data.size() != 2 || !data.get(0).isTextual() || !data.get(1).isTextual())
                throw new BusinessException("请选择本题的知识点");
            String subject = data.get(0).asText();
            String name = normalizePoint(data.get(1).asText());
            var authorized = db.query("""
                    SELECT p.subject, a.knowledge_points,
                           (SELECT kp.name FROM t_knowledge_point kp WHERE kp.id=q.knowledge_point_id) AS point_name
                    """ + WRONG_ANSWERS + " AND p.id=? AND q.id=?", (rs, row) ->
                    subject.equals(rs.getString("subject")) && !name.isBlank() &&
                            (name.equals(normalizePoint(rs.getString("point_name"))) ||
                             fields.points(rs.getString("knowledge_points")).stream().anyMatch(point ->
                                     name.equals(normalizePoint(point.name())))),
                    account.tenant(), account.user().toString(), account.user(), check.practiceId(), check.questionId());
            if (!authorized.contains(true)) throw new BusinessException("错题或知识点不在当前学生的复习范围内");
            topic = json.writeValueAsString(List.of(subject, name));
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new BusinessException("请选择本题的知识点");
        }
        var now = java.time.LocalDateTime.now(ZONE);
        db.update("""
                INSERT INTO t_study_review_attempt(student_id,tenant_id,practice_id,question_id,topic,topic_hash,
                    review_day,reviewed_at,correct,variant,answer)
                VALUES (?,?,?,?,?,UNHEX(SHA2(CONCAT(COALESCE(CAST(? AS CHAR),'none'), ':', ?),256)),?,?,?,?,?)
                ON DUPLICATE KEY UPDATE id=id
                """, account.user(), account.tenant(), check.practiceId(), check.questionId(),
                topic, account.tenant(), topic, now.toLocalDate(), now, check.correct(), check.variant(), check.answer());
        return db.queryForObject("""
                SELECT reviewed_at,review_day,correct,variant,answer FROM t_study_review_attempt
                WHERE student_id=? AND tenant_id <=> ? AND topic_hash=UNHEX(SHA2(CONCAT(COALESCE(CAST(? AS CHAR),'none'), ':', ?),256)) AND review_day=?
                """, (rs, row) -> attempt(rs), account.user(), account.tenant(), account.tenant(), topic, now.toLocalDate());
    }

    private static String normalizePoint(String value) {
        return value == null ? "" : java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).strip();
    }

    private static StudyAttempt attempt(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StudyAttempt(rs.getObject("reviewed_at", java.time.LocalDateTime.class)
                .atZone(ZONE).toInstant().toString(), rs.getObject("review_day", LocalDate.class),
                rs.getBoolean("correct"), rs.getString("variant"), rs.getString("answer"));
    }

    private void requireStudent(PracticeAccess.Account account) {
        if (!"STUDENT".equals(account.role())) throw new BusinessException("复习任务仅供学生本人使用");
    }
}
