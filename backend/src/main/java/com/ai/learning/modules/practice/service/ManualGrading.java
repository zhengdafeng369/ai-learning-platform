package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.modules.practice.entity.Practice;
import lombok.RequiredArgsConstructor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.text.Normalizer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 人工批改：为教师提供原图页与分页视图，并在教师提交判定后覆盖单题得分、重算整卷结果。
 *
 * <p>写操作与影响：submit 会在事务内更新该题的作答记录与判定状态、同步题目分值/题干（可覆盖 OCR 结果）、
 * 重算练习得分与总分，并记录人工审核来源（t_practice_grading_source），因此会改变报告与错题集的口径。
 * 权限同时受 PracticeAccess（数据范围）与 FeaturePermissions（功能权限）约束；
 * 已生成手写相似题的练习不允许再人工批改（与重跑互斥），调用方需把业务异常提示给用户。</p>
 *
 * <p>一致性约束：题目与作答分别按 practice + question 定位，提交时校验分值不超过题目满分；
 * 文本类字段在入库前做规范化处理，避免同一答案因空格/全半角差异被判成不同。</p>
 */
@Service
@RequiredArgsConstructor
public class ManualGrading {
    private final JdbcTemplate db;
    private final PracticeAccess access;
    private final PracticeService practices;
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;
    private final com.ai.learning.modules.permissions.FeaturePermissions permissions;

    public record ReviewOption(String label, String text) {}
    public record WebReview(Integer questionNo, String stem, String type, List<ReviewOption> options,
                            String standardAnswer, List<String> solutionSteps, List<String> knowledgePoints,
                            BigDecimal maximum) {}
    public record Submission(String studentAnswer, BigDecimal score, Boolean blank, String note, WebReview webReview, String verdict, Integer complexity, String feedback, String errorReason) {
        public Submission(String studentAnswer, BigDecimal score, Boolean blank, String note) {
            this(studentAnswer, score, blank, note, null, null, null, null, null);
        }
        public Submission(String studentAnswer, BigDecimal score, Boolean blank, String note, WebReview webReview) {
            this(studentAnswer, score, blank, note, webReview, null, null, null, null);
        }
    }
    public record Totals(BigDecimal studentScore, int pending, int correct, int wrong, int blank) {}
    public record Page(String id, int imageType, int sortOrder) {}
    private record Pending(long id, int number, String answer, BigDecimal maximum, String reason, String subject, String figures) {}

    private static final String REVIEWABLE = """
            (status=2 OR (status=3 AND graded_before=1 AND finish_time IS NOT NULL
              AND error_msg IN ('整卷作答无法可靠判定，请检查原图后补传或重新批改',
                                '备用作答识别服务不可用，所有题目待核。请查看详情，并联系管理员恢复识别服务。',
                                'DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。')))
            """;

    /** 错因固定标签：人工改判也按这五个标签归一化，学情报告才能统一归类。 */
    private static final List<String> REASON_TAGS = List.of("计算错误", "概念不清", "步骤缺失", "审题错误", "未作答");
    private static final Pattern REASON_TAG = Pattern.compile("^【([^】]{2,6})】");

    /**
     * 判断当前账号能否对该练习执行人工判分。
     * <p>
     * 只读，不写库。需同时满足：数据范围可读（PracticeAccess）；操作者是平台账号、机构管理员或负责该学生的教师；
     * 非平台账号需具备人工判分功能权限；该练习尚未生成手写相似题记录（与重跑互斥）；
     * 练习状态为已完成（2），或失败（3）但属于可复核失败（整卷无法判定/识别服务不可用）。
     *
     * @param actor    当前账号上下文
     * @param practice 练习实体，可为 null
     * @return true 表示可判分
     */
    public boolean canGrade(PracticeAccess.Account actor, Practice practice) {
        if (practice == null || !access.canRead(actor, practice)) return false;
        boolean reviewer = actor.platform() || actor.institutionAdmin()
                || "TEACHER".equals(actor.role()) && (access.canManage(actor, practice)
                    || access.directlyManagedStudents(actor).stream()
                        .anyMatch(student -> student.id().equals(practice.getStudentCode())));
        if (!reviewer || (!actor.platform() && !permissions.manualGradingAllowed(actor.role())) || Boolean.TRUE.equals(db.query("""
                SELECT 1 FROM t_similar_written_review WHERE graded_practice_id=?
                """, (ResultSetExtractor<Boolean>) java.sql.ResultSet::next, practice.getId()))) return false;
        if (Byte.valueOf((byte) 2).equals(practice.getStatus())) return true;
        return Byte.valueOf((byte) 3).equals(practice.getStatus())
                && Boolean.TRUE.equals(db.query("SELECT 1 FROM t_practice WHERE id=? AND " + REVIEWABLE,
                        (ResultSetExtractor<Boolean>) java.sql.ResultSet::next, practice.getId()));
    }

    /**
     * 列出该练习的分页图（人工判分页使用的题目切图），按图片类型与序号排序。
     * <p>
     * 只读，不写库。
     *
     * @param actor      当前账号上下文
     * @param practiceId 练习 ID
     * @return 分页图列表，无图时为空列表
     * @throws BusinessException 无判分权限或练习尚未批改完成
     */
    public List<Page> pages(PracticeAccess.Account actor, long practiceId) {
        requireGradingAccess(actor, practiceId);
        return storedPages(practiceId);
    }

    // 原图沿用批改结果的读取权限，供各状态的记录预览。
    /**
     * 列出该练习的原图页，权限按「可读该练习」放宽，供各状态的记录预览使用。
     * <p>
     * 只读，不写库。与 {@link #pages} 的区别是不要求可判分，也不要求练习已批改完成。
     *
     * @param actor      当前账号上下文
     * @param practiceId 练习 ID
     * @return 原图页列表，无图时为空列表
     * @throws BusinessException 无权读取该练习
     */
    public List<Page> originalPages(PracticeAccess.Account actor, long practiceId) {
        if (!canReadOriginals(actor, practiceId)) throw new BusinessException("无权查看该练习");
        return storedPages(practiceId);
    }

    private List<Page> storedPages(long practiceId) {
        return db.query("""
                SELECT id, image_type, sort_order FROM t_practice_image
                WHERE practice_id=? ORDER BY image_type, sort_order, id
                """, (rs, row) -> new Page(rs.getString("id"), rs.getInt("image_type"), rs.getInt("sort_order")), practiceId);
    }

    /**
     * 取单张分页图的存储路径（读取图片用）。
     * <p>
     * 只读，不写库；查询同时绑定练习 ID 与图片 ID，避免跨记录读取。
     *
     * @param actor      当前账号上下文
     * @param practiceId 练习 ID
     * @param imageId    图片 ID
     * @return 文件路径；图片不存在时返回 null
     * @throws BusinessException 无判分权限或练习尚未批改完成
     */
    public String pagePath(PracticeAccess.Account actor, long practiceId, long imageId) {
        requireGradingAccess(actor, practiceId);
        return storedPagePath(practiceId, imageId);
    }

    /**
     * 取单张原图的存储路径，供记录预览展示（不要求可判分）。
     * <p>
     * 只读，不写库。
     *
     * @param actor      当前账号上下文
     * @param practiceId 练习 ID
     * @param imageId    图片 ID
     * @return 文件路径；无权读取或图片不存在时返回 null
     */
    public String originalPagePath(PracticeAccess.Account actor, long practiceId, long imageId) {
        return canReadOriginals(actor, practiceId) ? storedPagePath(practiceId, imageId) : null;
    }

    private boolean canReadOriginals(PracticeAccess.Account actor, long practiceId) {
        return access.canRead(actor, practices.getById(practiceId));
    }

    private String storedPagePath(long practiceId, long imageId) {
        // 同时绑定记录和图片 ID，避免跨记录读取。
        return db.query("""
                SELECT file_path FROM t_practice_image WHERE practice_id=? AND id=?
                """, rs -> rs.next() ? rs.getString("file_path") : null, practiceId, imageId);
    }

    /**
     * 提交一道题的人工判分结果，并重算整卷统计。
     * <p>
     * 事务内先对练习行与作答行加 {@code FOR UPDATE}，避免与重跑/删除/重复提交并发；
     * 支持两种用法：① 判分（给出作答与分数，可附带教师编辑后的题干/标准答案/解题步骤/知识点）；
     * ② 改判（给出 verdict = correct/wrong/blank/ungraded 并同步复杂度、错因、反馈）。
     * 错因统一走固定标签【计算错误/概念不清/步骤缺失/审题错误/未作答】，无法归类时保留原文，
     * 以保证学情报告能统一归类。
     * <p>
     * 副作用：写库更新 t_student_answer（作答、判定、得分、错因、反馈、解题步骤、知识点），
     * 可覆盖 t_question 的题干/标准答案/解题步骤/分值/题型并清理复用索引与 OCR 缓存，
     * 记录 t_practice_manual_grade 与 t_practice_grading_source 审核来源，重算并回写 t_practice 的
     * correct/wrong/blank 计数（判分过程中 student_score 置空，失败状态在全部判完时置为已完成），
     * 最后调用套餐结算确认占用（改报告与错题集口径）。
     *
     * @param actor      当前账号上下文
     * @param practiceId 练习 ID
     * @param questionId 题目 ID
     * @param submission 教师提交的作答、得分、是否空白、修改依据，以及可选的试卷编辑与改判参数
     * @return 重算后的整卷统计（待判/正确/错误/空白题数）
     * @throws BusinessException 无判分权限；判定取值非法；复杂度、反馈或错因超限；练习状态已变化；
     *                           该题已复核或不可判分；分数越界、超过题目满分或与空白状态矛盾；
     *                           修改依据为空；编辑后的题干/答案/选项/知识点不合法
     */
    @Transactional
    public Totals submit(PracticeAccess.Account actor, long practiceId, long questionId, Submission submission) {
        requireGradingAccess(actor, practiceId);
        boolean verdictEdit = submission.verdict() != null;
        if (verdictEdit && !List.of("correct", "wrong", "blank", "ungraded").contains(submission.verdict())) {
            throw new BusinessException("题目判定无效");
        }
        if (verdictEdit && (submission.complexity() != null && (submission.complexity() < 1 || submission.complexity() > 3)
                || submission.feedback() != null && submission.feedback().length() > 2000
                || submission.errorReason() != null && submission.errorReason().length() > 200)) {
            throw new BusinessException("请核对复杂度、错因和反馈");
        }
        // Serialize concurrent grade submissions and the existing rerun/delete operations.
        var locked = db.query("SELECT status FROM t_practice WHERE id=? AND COALESCE(deleted,0)=0 AND "
                + REVIEWABLE + " AND NOT EXISTS (SELECT 1 FROM t_similar_written_review WHERE graded_practice_id=?) FOR UPDATE",
                rs -> rs.next() ? rs.getInt("status") : null, practiceId, practiceId);
        if (locked == null) throw new BusinessException("练习状态已变化，请刷新");

        var rows = db.query("""
                SELECT a.id, q.question_no, a.student_answer, q.score, a.error_reason, p.subject, q.figure_paths
                FROM t_question q JOIN t_practice p ON p.id=q.exam_activity_id
                JOIN t_student_answer a ON a.question_id=q.id AND a.exam_activity_id=p.id AND a.student_code=p.student_code
                WHERE p.id=? AND q.id=? AND q.deleted=0 AND (? OR a.grade_status='ungraded') FOR UPDATE
                """, (rs, row) -> new Pending(rs.getLong("id"), rs.getInt("question_no"), rs.getString("student_answer"),
                rs.getBigDecimal("score"), rs.getString("error_reason"), rs.getString("subject"), rs.getString("figure_paths")), practiceId, questionId, verdictEdit);
        if (rows.size() != 1) throw new BusinessException("该题已复核或不可判分，请刷新");
        var target = rows.get(0);
        var score = submission.score();
        String answer = submission.studentAnswer() == null ? "" : submission.studentAnswer().strip();
        String note = submission.note() == null ? "" : submission.note().strip();
        boolean blank = verdictEdit ? "blank".equals(submission.verdict()) : Boolean.TRUE.equals(submission.blank());
        var review = submission.webReview();
        BigDecimal maximum = target.maximum() != null ? target.maximum() : review == null ? null : review.maximum();
        boolean invalidScore = !verdictEdit && (maximum == null || maximum.signum() < 0
                || maximum.compareTo(BigDecimal.valueOf(1000)) > 0 || maximum.stripTrailingZeros().scale() > 2
                || score == null || score.signum() < 0 || score.stripTrailingZeros().scale() > 2
                || score.compareTo(maximum) > 0 || (blank && score.signum() != 0));
        if (invalidScore || note.isEmpty() || note.length() > 500 || answer.length() > 1000
                || (blank ? !answer.isEmpty() : answer.isEmpty() && !"ungraded".equals(submission.verdict()))) {
            throw new BusinessException("请核对学生作答和修改依据");
        }
        if (review != null) {
            if (verdictEdit) {
                db.update("""
                        INSERT INTO t_practice_grading_source(practice_id,question_id,source_kind,details)
                        SELECT ?,?,'manual_review',JSON_OBJECT('reviewer_id',CAST(? AS CHAR),'content_edited',true,
                              'previous_content',content,'previous_answer',answer,'previous_steps',solution_steps,
                              'previous_type',type,'previous_complexity',cognitive_complexity)
                        FROM t_question WHERE id=? AND exam_activity_id=?
                        """, practiceId, questionId, actor.user(), questionId, practiceId);
            }
            storeWebReview(practiceId, questionId, target, review, maximum, score, answer, blank, verdictEdit);
            if (verdictEdit) db.update("UPDATE t_question SET cognitive_complexity=? WHERE id=? AND exam_activity_id=?",
                    submission.complexity(), questionId, practiceId);
        }
        String status = verdictEdit ? submission.verdict() : blank ? "blank" : score.compareTo(maximum) == 0 ? "correct" : "wrong";
        Boolean correct = blank || status.equals("ungraded") ? null : status.equals("correct");
        // 人工填写或沿用下来的错因统一补固定标签，避免学情报告把它归为「未归类」。
        String reason = blank ? "未作答"
                : verdictEdit && submission.errorReason() != null && !submission.errorReason().isBlank()
                    ? submission.errorReason()
                    : status.equals("wrong") ? note : null;
        reason = taggedReason(reason, status);
        if (reason.length() > 200) reason = reason.substring(0, 200);
        Integer errorType = "correct".equals(status) || "ungraded".equals(status) ? null : errorTypeOf(reason);
        db.update("""
                INSERT INTO t_practice_manual_grade(practice_id, question_id, answer_id, reviewer_id,
                    previous_answer, previous_reason, student_answer, awarded_score, grade_status, review_note)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, practiceId, questionId, target.id(), actor.user(), target.answer(), target.reason(),
                answer, null, status, note);
        db.update("""
                INSERT INTO t_practice_grading_source(practice_id,question_id,source_kind,details)
                VALUES (?,?,?,JSON_OBJECT('reviewer_id',CAST(? AS CHAR),'answer_id',CAST(? AS CHAR)))
                """, practiceId, questionId, review == null || verdictEdit ? "manual_review" : "qwen_web_review", actor.user(), target.id());
        db.update("""
                UPDATE t_student_answer SET student_answer=?, obtain_score=?, grade_status=?, is_correct=?,
                    error_reason=?, error_type=?, feedback=?, update_time=NOW() WHERE id=?
                """, answer, null, status, correct, reason, errorType,
                verdictEdit && submission.feedback() != null ? submission.feedback() : note, target.id());

        var totals = db.queryForObject("""
                SELECT
                    SUM(CASE WHEN a.grade_status IN ('correct','wrong','blank') THEN 0 ELSE 1 END) AS pending,
                    SUM(a.grade_status='correct') AS correct_count,
                    SUM(a.grade_status='wrong') AS wrong_count,
                    SUM(a.grade_status='blank') AS blank_count
                FROM t_practice p JOIN t_question q ON q.exam_activity_id=p.id AND q.deleted=0
                LEFT JOIN t_student_answer a ON a.question_id=q.id AND a.exam_activity_id=p.id AND a.student_code=p.student_code
                WHERE p.id=? GROUP BY p.id
                """, (rs, row) -> new Totals(null, rs.getInt("pending"),
                rs.getInt("correct_count"), rs.getInt("wrong_count"), rs.getInt("blank_count")), practiceId);
        db.update("""
                UPDATE t_practice SET student_score=NULL, correct_count=?, wrong_count=?, blank_count=?, update_time=NOW()
                WHERE id=?
                """, totals.correct(), totals.wrong(), totals.blank(), practiceId);
        if (locked == 3 && totals.pending() == 0) {
            db.update("UPDATE t_practice SET status=2,error_msg=NULL WHERE id=?", practiceId);
        }
        packageUsage.settleManualGrading(practiceId);
        return totals;
    }

    private void storeWebReview(long practiceId, long questionId, Pending target, WebReview review,
                                BigDecimal maximum, BigDecimal score, String student, boolean blank, boolean manualEdit) {
        Map<String, Integer> types = Map.of("选择题", 1, "单选题", 1, "多选题", 2, "判断题", 3,
                "填空题", 4, "问答题", 5);
        Integer type = review.type() == null ? null : types.get(review.type());
        if (review.questionNo() == null || review.questionNo() != target.number() || type == null
                || review.stem() == null || review.stem().isBlank() || review.stem().length() > 32000
                || review.standardAnswer() == null || !manualEdit && review.standardAnswer().isBlank()
                || review.standardAnswer().length() > 500 || review.options() == null
                || !validLines(review.solutionSteps(), 4000) || !validLines(review.knowledgePoints(), 150)) {
            throw new BusinessException("请核对导入的千问题号、题干、标准答案和解析");
        }
        if (contentLength(review) > 16000) throw new BusinessException("千问返回的题干和选项总长度超限");
        if (!manualEdit && target.maximum() != null && review.maximum() != null && maximum.compareTo(review.maximum()) != 0) {
            throw new BusinessException("千问返回的满分与试卷记录不一致");
        }
        StringBuilder content = new StringBuilder(review.stem().strip());
        Map<String, String> options = new HashMap<>();
        for (ReviewOption option : review.options()) {
            if (option == null || option.label() == null || !option.label().matches("[A-H]")
                    || option.text() == null || option.text().isBlank() || option.text().length() > 2000
                    || option.text().contains("\n") || option.text().contains("\r")
                    || options.putIfAbsent(option.label(), compact(option.text())) != null) {
                throw new BusinessException("千问返回的选项字母或内容无效");
            }
            content.append("\n【选项】").append(option.label()).append(". ").append(option.text().strip());
        }
        String standard = review.standardAnswer().strip();
        if (type <= 2) {
            if (options.size() < 2 || new HashSet<>(options.values()).size() != options.size()) {
                throw new BusinessException("请选择内容完整且互不重复的选项");
            }
            Set<String> expected = standard.isBlank() ? Set.of() : selection(standard, options, type == 2);
            if (!blank && !manualEdit) {
                boolean matches = expected.equals(selection(student, options, type == 2));
                if (score.compareTo(matches ? maximum : BigDecimal.ZERO) != 0) {
                    throw new BusinessException("所填得分与学生选择及标准选项内容不一致");
                }
            }
        } else if (!options.isEmpty()) {
            throw new BusinessException("千问返回的题型与选项不一致");
        }
        try {
            ObjectMapper json = new ObjectMapper();
            String steps = json.writeValueAsString(review.solutionSteps());
            String points = json.writeValueAsString(preservedPoints(json, target.id(), review.knowledgePoints()));
            db.update("UPDATE t_question SET content=?, answer=?, solution_steps=?, score=?, type=?, update_time=NOW() WHERE id=? AND exam_activity_id=?",
                    content.toString(), standard, steps, maximum, type, questionId, practiceId);
            db.update("UPDATE t_student_answer SET solution_steps=?, knowledge_points=? WHERE id=?", steps, points, target.id());
            // Replaced material must no longer be found by the old fingerprint.
            db.update("DELETE FROM t_practice_reuse_index WHERE practice_id=? AND question_id=?", practiceId, questionId);
            db.update("DELETE FROM t_practice_paper_ocr_cache WHERE practice_id=?", practiceId);
            indexWebReview(json, practiceId, questionId, target, review.stem(), type, options);
        } catch (JsonProcessingException e) {
            throw new BusinessException("无法保存千问解析，请重新导入");
        }
    }

    /**
     * 人工改判只维护知识点名称：已有名称保留掌握情况、小问证据和应用复杂度，
     * 避免一次判定修改把逐题知识点表现整段清空。
     */
    private List<Map<String, Object>> preservedPoints(ObjectMapper json, long answerId, List<String> names) {
        var existing = new LinkedHashMap<String, Map<String, Object>>();
        String raw = db.query("SELECT knowledge_points FROM t_student_answer WHERE id=?",
                rs -> rs.next() ? rs.getString(1) : null, answerId);
        if (raw != null && !raw.isBlank()) {
            try {
                for (JsonNode item : json.readTree(raw)) {
                    String name = item.path("name").asText("").strip();
                    if (name.isEmpty()) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> value = json.convertValue(item, Map.class);
                    existing.putIfAbsent(name, value);
                }
            } catch (JsonProcessingException | IllegalArgumentException ignored) {
                // 旧数据格式异常时按仅名称写入，不影响本次判分。
            }
        }
        return mergePoints(existing, names);
    }

    /** 按名称保留已有知识点对象；没有结构化数据的名称只写 name。 */
    static List<Map<String, Object>> mergePoints(Map<String, Map<String, Object>> existing, List<String> names) {
        var result = new ArrayList<Map<String, Object>>();
        for (String name : names) {
            result.add(existing.getOrDefault(name, Map.<String, Object>of("name", name)));
        }
        return result;
    }

    /** 人工错因统一补【计算错误】等固定标签；无法归类时保持原文。 */
    static String taggedReason(String reason, String status) {
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty()) return "blank".equals(status) ? "【未作答】" : "";
        if (REASON_TAG.matcher(text).find()) return text;
        String tag = inferredTag(text);
        if (tag.isEmpty() && "blank".equals(status)) tag = "未作答";
        return tag.isEmpty() ? text : "【" + tag + "】" + text;
    }

    private static String inferredTag(String text) {
        if (text.contains("概念") || text.contains("知识")) return "概念不清";
        if (text.contains("计算")) return "计算错误";
        if (text.contains("审题")) return "审题错误";
        if (text.contains("步骤") || text.contains("策略")) return "步骤缺失";
        if (text.contains("未作答") || text.contains("空白") || text.contains("未答")) return "未作答";
        return "";
    }

    /** 与批改入库的 error_type 保持一致：概念/知识 1、计算 2、审题 3、未作答 4、步骤 5。 */
    static Integer errorTypeOf(String reason) {
        var matcher = REASON_TAG.matcher(reason == null ? "" : reason.strip());
        if (!matcher.find() || !REASON_TAGS.contains(matcher.group(1))) return null;
        return switch (matcher.group(1)) {
            case "概念不清" -> 1;
            case "计算错误" -> 2;
            case "审题错误" -> 3;
            case "未作答" -> 4;
            case "步骤缺失" -> 5;
            default -> null;
        };
    }

    private int contentLength(WebReview review) {
        return review.stem().length() + review.options().stream()
                .filter(option -> option != null && option.text() != null).mapToInt(option -> option.text().length() + 16).sum();
    }

    private void indexWebReview(ObjectMapper json, long practiceId, long questionId, Pending target,
                                String stem, int type, Map<String, String> options) throws JsonProcessingException {
        String subject = target.subject() == null ? "JHighSchool_Math" : target.subject();
        boolean hasFigures = target.figures() != null && !target.figures().isBlank()
                && !"[]".equals(target.figures().strip());
        if (SubjectRules.discipline(subject).isEmpty() || hasFigures
                || stem.matches("(?s).*(如图|下图|上图|图中|附图|见图|如表|下表|上表|表中|阅读|材料|短文|上文|下文|根据.{0,6}图).*")) return;
        String normalized = compact(stem);
        if (type <= 2) normalized = normalized.replaceFirst("[（(][）)][。.]?$", "()");
        String kind = switch (type) {
            case 1 -> "选择题";
            case 2 -> "多选题";
            case 3 -> "判断题";
            case 4 -> "填空题";
            default -> "问答题";
        };
        var key = List.of("question-v2", SubjectRules.schoolSubject(subject), kind, normalized,
                options.values().stream().sorted().toList());
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(key).getBytes(StandardCharsets.UTF_8)));
            db.update("""
                    INSERT INTO t_practice_reuse_index
                        (question_id,practice_id,scope_key,paper_hash,question_hash,question_position)
                    SELECT ?, id, IF(COALESCE(tenant_id,0)=0,CONCAT('user:',user_id),CONCAT('tenant:',tenant_id)),
                           NULL, ?, ?
                    FROM t_practice WHERE id=? AND user_id IS NOT NULL AND user_id<>0
                    """, questionId, hash, target.number() - 1, practiceId);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private boolean validLines(List<String> lines, int length) {
        return lines != null && lines.size() <= 30 && lines.stream()
                .allMatch(line -> line != null && !line.isBlank() && line.length() <= length);
    }

    private Set<String> selection(String value, Map<String, String> options, boolean multiple) {
        String labels = Normalizer.normalize(value, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT)
                .replaceAll("[\\s,、()]", "");
        if (!labels.matches(multiple ? "[A-H]{1,8}" : "[A-H]")) {
            throw new BusinessException("千问返回的选择题答案应为有效选项字母");
        }
        Set<String> selected = new HashSet<>();
        for (char label : labels.toCharArray()) {
            String text = options.get(String.valueOf(label));
            if (text == null) throw new BusinessException("答案引用了不存在的选项");
            selected.add(text);
        }
        return selected;
    }

    private String compact(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("\\\\(?:left|right)(?![A-Za-z])", "").replaceAll("(?U)\\s+", "");
    }

    private void requireGradingAccess(PracticeAccess.Account actor, long practiceId) {
        if (!canGrade(actor, practices.getById(practiceId))) {
            throw new BusinessException("无权人工判分，或练习尚未批改完成");
        }
    }
}
