package com.ai.learning.modules.english.service;

import com.ai.learning.modules.english.dto.EnglishProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 英语学科画像：只读聚合，不调模型、不写库，供学情报告内嵌输出。
 * <p>
 * 全程按学科白名单取数，并限定 tenant_id 与 student_code，与报告既有聚合口径一致；
 * 其它学科的请求由 {@link #covers(String)} 拦截，不会触达本服务的查询。
 * 题型、难度与样本量限定在报告周期内，稳定度跨周期累计最近作答。
 */
@Service
@RequiredArgsConstructor
public class EnglishProfileService {
    /** 英语学科编码白名单，写死，避免模糊匹配把其它学科带进来。 */
    private static final List<String> SUBJECTS = List.of("JHighSchool_English", "SHighSchool_English");
    /** 判定下限：有效作答不足 8 题不下结论。 */
    private static final int MIN_VALID = 8;
    /** 单难度样本下限：任一难度不足 3 题即不下结论。 */
    private static final int MIN_LEVEL_SAMPLES = 3;
    /** 高置信度所需的有效作答量。 */
    private static final int HIGH_CONFIDENCE_SAMPLE = 30;
    /** 稳定度取每个知识点最近几次作答。 */
    private static final int STABILITY_WINDOW = 5;
    /** 稳定度最低样本：少于该值记为样本不足。 */
    private static final int STABILITY_MIN = 3;
    /** 稳定度口径标识，随响应下发，避免与周期口径混淆。 */
    private static final String STABILITY_SCOPE = "history";
    /** 错因归类口径：当前由 error_reason 规则映射，后续接模型归因时改为 model。 */
    private static final String TAG_SOURCE = "error_reason";

    /** 报告周期过滤：与 current 口径一致，按考试或完成时间的日期闭区间。 */
    private static final String PERIOD = """
              AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ?
            """;

    /**
     * 作答明细的公共取数：先按 (试卷, 题号) 去重取最新一条，再把状态归一为
     * 有效 / 空白 / 未判定三态，与报告里 Answer 的归一规则保持一致。
     * 占位符顺序固定为 tenant_id、student_code、user_id，再追加 scope 自带的参数。
     * <p>
     * 难度为 1 且认知复杂度为空的行统一置为未标注：历史入库语句未带 difficulty 列，
     * 会命中列默认值 1，与真实简单题无法区分；若不剔除，这批题会被当成简单题
     * 计入难度曲线并拉低简单题正确率，导致分档错判为基础薄弱。
     */
    private static String answers(String scope) {
        return """
                WITH latest AS (
                    SELECT COALESCE(q.type, 0) AS type,
                           CASE WHEN q.difficulty = 1 AND q.cognitive_complexity IS NULL
                               THEN NULL ELSE q.difficulty END AS difficulty,
                           q.knowledge_point_id,
                           COALESCE(a.error_reason, '') AS error_reason,
                           a.is_correct, a.update_time, a.id AS answer_id,
                           CASE
                               WHEN COALESCE(a.error_reason,'') = '未识别到完整有效作答' THEN 'ungraded'
                               WHEN (a.grade_status IS NULL OR a.grade_status = 'wrong')
                                   AND TRIM(COALESCE(a.student_answer,'')) IN ('', '未作答') THEN 'ungraded'
                               ELSE a.grade_status
                           END AS status,
                           ROW_NUMBER() OVER (PARTITION BY p.id, a.question_id ORDER BY a.update_time DESC, a.id DESC) AS rn
                    FROM t_practice p
                    JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
                    JOIN t_question q ON q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0
                    WHERE p.tenant_id <=> ?
                      AND (p.student_code = ? OR (p.user_id = ? AND EXISTS (
                          SELECT 1 FROM t_user owner WHERE owner.id = p.user_id AND owner.user_no = p.student_code)))
                      AND COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
                      AND p.subject IN ('JHighSchool_English', 'SHighSchool_English')
                """ + scope + """
                ), answers AS (
                    SELECT type, difficulty, knowledge_point_id, error_reason, update_time, answer_id,
                           CASE WHEN is_correct IS NULL OR COALESCE(status,'') IN ('blank','ungraded')
                               THEN 0 ELSE 1 END AS graded,
                           CASE WHEN COALESCE(status,'') = 'blank' THEN 1 ELSE 0 END AS blank,
                           CASE WHEN is_correct IS NULL OR COALESCE(status,'') IN ('blank','ungraded')
                               THEN NULL ELSE CASE WHEN is_correct = 1 THEN 1 ELSE 0 END END AS outcome
                    FROM latest WHERE rn = 1
                )
                """;
    }

    private final JdbcTemplate db;

    /** 该科目是否需要输出英语画像：未指定科目（全科报告）或明确指定英语。 */
    public static boolean covers(String subject) {
        return subject == null || subject.isBlank() || SUBJECTS.contains(subject.strip());
    }

    /** 单个难度的样本量与正确率，判定只看这两个数。 */
    private record LevelStat(int samples, int rate) {}

    /**
     * 画像主入口：题型、难度与样本量取 [from, to] 报告周期，稳定度取全部历史。
     */
    public EnglishProfile profile(Long tenant, Long student, LocalDate from, LocalDate to) {
        var typeRates = new ArrayList<EnglishProfile.TypeRate>();
        var curve = new ArrayList<EnglishProfile.DifficultyCurve>();
        var levels = new HashMap<Integer, LevelStat>();
        var total = new int[2];
        db.query(answers(PERIOD) + """
                SELECT 'type' AS dimension, type AS bucket, SUM(graded) AS graded,
                       SUM(CASE WHEN graded = 1 AND outcome = 1 THEN 1 ELSE 0 END) AS correct,
                       SUM(blank) AS blank
                FROM answers GROUP BY type
                UNION ALL
                SELECT 'difficulty', difficulty, SUM(graded),
                       SUM(CASE WHEN graded = 1 AND outcome = 1 THEN 1 ELSE 0 END), SUM(blank)
                FROM answers WHERE difficulty BETWEEN 1 AND 3 GROUP BY difficulty
                UNION ALL
                SELECT 'all', 0, SUM(graded),
                       SUM(CASE WHEN graded = 1 AND outcome = 1 THEN 1 ELSE 0 END), SUM(blank)
                FROM answers
                """, (rs, row) -> {
            String dimension = rs.getString("dimension");
            int level = rs.getInt("bucket");
            int graded = rs.getInt("graded");
            int correct = rs.getInt("correct");
            int blank = rs.getInt("blank");
            int rate = rate(correct, graded + blank);
            switch (dimension) {
                case "type" -> typeRates.add(new EnglishProfile.TypeRate(level, graded, correct, rate));
                case "difficulty" -> {
                    curve.add(new EnglishProfile.DifficultyCurve(level, graded, correct, rate));
                    levels.put(level, new LevelStat(graded + blank, rate));
                }
                default -> {
                    total[0] = graded;
                    total[1] = graded - correct;
                }
            }
            return null;
        }, tenant, student.toString(), student, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        typeRates.sort(Comparator.comparingInt(EnglishProfile.TypeRate::type));
        curve.sort(Comparator.comparingInt(EnglishProfile.DifficultyCurve::level));
        return new EnglishProfile(level(total[0], levels), confidence(total[0], levels),
                typeRates, curve, stability(tenant, student), STABILITY_SCOPE,
                new EnglishProfile.Sample(total[0], total[1]),
                errorDensity(tenant, student, from, to), TAG_SOURCE);
    }

    /**
     * 错误密度：取本周期内英语错题，按 {@link ErrorTagRules} 把 error_reason 归到六类后计数。
     * 口径与 sample.wrong 同源（graded = 1 且 outcome = 0），因此 tagged + untagged 等于 wrong。
     * 密度按 tagged 归一；tagged 为 0 时三项均为 null，不下结论。
     */
    private EnglishProfile.ErrorDensity errorDensity(Long tenant, Long student, LocalDate from, LocalDate to) {
        List<String> reasons = db.query(answers(PERIOD) + """
                SELECT error_reason FROM answers WHERE graded = 1 AND outcome = 0
                """, (rs, row) -> rs.getString(1), tenant, student.toString(), student,
                from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        var counts = new EnumMap<ErrorTagRules.Tag, Integer>(ErrorTagRules.Tag.class);
        for (String reason : reasons) counts.merge(ErrorTagRules.classify(reason), 1, Integer::sum);
        int spelling = counts.getOrDefault(ErrorTagRules.Tag.SPELLING, 0);
        int morphology = counts.getOrDefault(ErrorTagRules.Tag.MORPHOLOGY, 0);
        int collocation = counts.getOrDefault(ErrorTagRules.Tag.COLLOCATION, 0);
        int pos = counts.getOrDefault(ErrorTagRules.Tag.POS, 0);
        int semantics = counts.getOrDefault(ErrorTagRules.Tag.SEMANTICS, 0);
        int unknown = counts.getOrDefault(ErrorTagRules.Tag.UNKNOWN, 0);
        int tagged = spelling + morphology + collocation + pos + semantics;
        return new EnglishProfile.ErrorDensity(tagged, unknown,
                density(spelling + semantics, tagged), density(morphology, tagged), density(collocation, tagged),
                new EnglishProfile.Counts(spelling, morphology, collocation, pos, semantics, unknown));
    }

    /** 密度取整百分比；归因样本少于 3 条或分母为 0 时返回 null，只给方向不给百分比。 */
    private Integer density(int part, int tagged) {
        return tagged < 3 ? null : (int) Math.round(part * 100d / tagged);
    }

    /**
     * 知识点稳定度：跨周期累计，每个知识点取最近 5 次有效作答的对错序列，
     * 少于 3 次记为样本不足，全对或全错记为稳定，其余为不稳定。
     */
    private EnglishProfile.Stability stability(Long tenant, Long student) {
        int[] counts = db.queryForObject(answers("") + """
                , sequence AS (
                    SELECT knowledge_point_id, outcome FROM (
                        SELECT knowledge_point_id, outcome,
                               ROW_NUMBER() OVER (PARTITION BY knowledge_point_id
                                   ORDER BY update_time DESC, answer_id DESC) AS seq_no
                        FROM answers WHERE knowledge_point_id IS NOT NULL AND outcome IS NOT NULL
                    ) ranked WHERE seq_no <= ?
                )
                SELECT COUNT(*),
                       COALESCE(SUM(samples < ?), 0),
                       COALESCE(SUM(samples >= ? AND (correct = 0 OR correct = samples)), 0),
                       COALESCE(SUM(samples >= ? AND correct > 0 AND correct < samples), 0)
                FROM (SELECT knowledge_point_id, COUNT(*) AS samples, SUM(outcome) AS correct
                      FROM sequence GROUP BY knowledge_point_id) per_point
                """, (rs, row) -> new int[]{rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)},
                tenant, student.toString(), student, STABILITY_WINDOW, STABILITY_MIN, STABILITY_MIN, STABILITY_MIN);
        return counts == null ? new EnglishProfile.Stability(0, 0, 0)
                : new EnglishProfile.Stability(counts[2], counts[3], counts[1]);
    }

    /**
     * 三档判定：有效作答不足或任一难度样本不足都不下结论；
     * 简单题掉队判弱，中档题稳过判强，其余归中等。
     */
    private String level(int graded, Map<Integer, LevelStat> levels) {
        if (graded < MIN_VALID) return "unknown";
        if (!List.of(1, 2, 3).stream().allMatch(level -> enough(levels.get(level)))) return "unknown";
        if (levels.get(1).rate() < 70) return "weak";
        if (levels.get(2).rate() >= 90) return "advanced";
        return "middle";
    }

    /** 置信度：样本足够且三个难度都有样本才算高。 */
    private String confidence(int graded, Map<Integer, LevelStat> levels) {
        if (graded < MIN_VALID) return "low";
        boolean everyLevel = List.of(1, 2, 3).stream().allMatch(level -> enough(levels.get(level)));
        return graded >= HIGH_CONFIDENCE_SAMPLE && everyLevel ? "high" : "medium";
    }

    /** 该难度样本是否足够参与判定。 */
    private boolean enough(LevelStat stat) {
        return stat != null && stat.samples() >= MIN_LEVEL_SAMPLES;
    }

    private int rate(int correct, int total) {
        return total <= 0 ? 0 : (int) Math.round(correct * 100d / total);
    }
}
