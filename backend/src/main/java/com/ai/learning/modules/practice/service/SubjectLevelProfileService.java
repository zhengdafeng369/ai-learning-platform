package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.dto.LevelProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 全学科分层画像：只读聚合，不调模型、不写库，供学情报告内嵌输出。
 * <p>
 * 与英语画像的区别只有取数范围：学科白名单从配置读取，按请求科目收敛，
 * 判定逻辑抽到 {@link LevelProfileRules}，各学科共用同一套算法。
 * 取数口径（去重、三态归一、脏难度置空）与英语画像保持一致，便于两条链路对账。
 */
@Service
@RequiredArgsConstructor
public class SubjectLevelProfileService {
    /** 稳定度口径标识：跨周期累计，避免与周期口径混淆。 */
    private static final String STABILITY_SCOPE = "history";

    /** 报告周期过滤：与 current 口径一致，按考试或完成时间的日期闭区间。 */
    private static final String PERIOD = """
              AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ?
            """;

    private final JdbcTemplate db;
    private final LevelProfileSettings settings;

    /** 该科目是否需要输出分层：未指定科目（全科）或科目在白名单内。 */
    public boolean covers(String subject) {
        if (subject == null || subject.isBlank()) {
            return true;
        }
        return LevelProfileRules.subjects(settings).contains(subject.strip());
    }

    /** 分层主入口：题型、难度与样本量取 [from, to] 报告周期，稳定度取全部历史。 */
    public LevelProfile profile(Long tenant, Long student, String subject, LocalDate from, LocalDate to) {
        List<String> subjects = subject == null || subject.isBlank()
                ? LevelProfileRules.subjects(settings) : List.of(subject.strip());
        var rules = LevelProfileRules.resolve(settings, subject);
        var typeRates = new ArrayList<LevelProfile.TypeRate>();
        var curve = new ArrayList<LevelProfile.DifficultyPoint>();
        var levels = new HashMap<Integer, LevelProfileRules.LevelStat>();
        var total = new int[2];
        // 参数顺序固定：租户、学生三件套 → 学科白名单 → 周期上下界。
        // 逐个 add 而不是 List.of：租户允许为 null（平台口径），List.of 会直接抛 NPE。
        var args = new ArrayList<Object>();
        args.add(tenant);
        args.add(student.toString());
        args.add(student);
        args.addAll(subjects);
        args.add(from.atStartOfDay());
        args.add(to.plusDays(1).atStartOfDay());
        db.query(answers(PERIOD, subjects.size()) + """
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
            int bucket = rs.getInt("bucket");
            int graded = rs.getInt("graded");
            int correct = rs.getInt("correct");
            int blank = rs.getInt("blank");
            int rate = LevelProfileRules.rate(correct, graded + blank);
            switch (dimension) {
                case "type" -> typeRates.add(new LevelProfile.TypeRate(bucket, graded, correct, rate));
                case "difficulty" -> {
                    curve.add(new LevelProfile.DifficultyPoint(bucket, graded, correct, rate));
                    levels.put(bucket, new LevelProfileRules.LevelStat(graded + blank, rate));
                }
                default -> {
                    total[0] = graded;
                    total[1] = graded - correct;
                }
            }
            return null;
        }, args.toArray());
        typeRates.sort(Comparator.comparingInt(LevelProfile.TypeRate::type));
        curve.sort(Comparator.comparingInt(LevelProfile.DifficultyPoint::level));
        var thresholds = new LevelProfile.Thresholds(rules.minValid(), rules.minLevelSamples(),
                rules.highConfidenceSample(), rules.weakRateBelow(), rules.advancedRateAtLeast(),
                rules.stabilityWindow(), rules.stabilityMin());
        return new LevelProfile(
                LevelProfileRules.level(rules, total[0], levels),
                LevelProfileRules.confidence(rules, total[0], levels),
                thresholds, typeRates, curve, stability(tenant, student, subjects, rules),
                STABILITY_SCOPE, new LevelProfile.Sample(total[0], total[1]), subjects);
    }

    /**
     * 知识点稳定度：跨周期累计，每个知识点取最近 N 次有效作答的对错序列，
     * 少于下限记为样本不足，全对或全错记为稳定，其余为不稳定。
     */
    private LevelProfile.Stability stability(Long tenant, Long student, List<String> subjects,
                                             LevelProfileRules.Rules rules) {
        var args = new ArrayList<Object>();
        args.add(tenant);
        args.add(student.toString());
        args.add(student);
        args.addAll(subjects);
        args.add(rules.stabilityWindow());
        args.add(rules.stabilityMin());
        args.add(rules.stabilityMin());
        args.add(rules.stabilityMin());
        int[] counts = db.queryForObject(answers("", subjects.size()) + """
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
                args.toArray());
        return counts == null ? new LevelProfile.Stability(0, 0, 0)
                : new LevelProfile.Stability(counts[2], counts[3], counts[1]);
    }

    /**
     * 作答明细的公共取数：按 (试卷, 题号) 去重取最新一条，状态归一为有效 / 空白 / 未判定三态。
     * <p>
     * 难度为 1 且认知复杂度为空的行统一置为未标注：历史入库语句未带 difficulty 列，
     * 会命中列默认值 1，与真实简单题无法区分，不剔除会把整批题当成简单题并拉低简单题正确率。
     */
    private static String answers(String scope, int subjectCount) {
        String placeholders = String.join(",", java.util.Collections.nCopies(subjectCount, "?"));
        return """
                WITH latest AS (
                    SELECT COALESCE(q.type, 0) AS type,
                           CASE WHEN q.difficulty = 1 AND q.cognitive_complexity IS NULL
                               THEN NULL ELSE q.difficulty END AS difficulty,
                           q.knowledge_point_id,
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
                      AND p.subject IN (%s)
                """.formatted(placeholders) + scope + """
                ), answers AS (
                    SELECT type, difficulty, knowledge_point_id, update_time, answer_id,
                           CASE WHEN is_correct IS NULL OR COALESCE(status,'') IN ('blank','ungraded')
                               THEN 0 ELSE 1 END AS graded,
                           CASE WHEN COALESCE(status,'') = 'blank' THEN 1 ELSE 0 END AS blank,
                           CASE WHEN is_correct IS NULL OR COALESCE(status,'') IN ('blank','ungraded')
                               THEN NULL ELSE CASE WHEN is_correct = 1 THEN 1 ELSE 0 END END AS outcome
                    FROM latest WHERE rn = 1
                )
                """;
    }
}
