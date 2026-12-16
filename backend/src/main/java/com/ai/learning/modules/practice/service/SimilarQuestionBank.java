package com.ai.learning.modules.practice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 相似题题库的读写与去重指纹：负责取原题的考点集合（主考点 + 关联考点）、
 * 在已校验题库中找同类题、判断学生是否已做过、以及把新题落库并附上指纹。
 *
 * <p>隔离约束：候选查询按租户（合并业务的库表通过 tenant_id 过滤，个人生成的记录还要求同一学生），
 * 且从不读取其他学生的作答内容，只看题干与标准答案。</p>
 *
 * <p>去重语义：fingerprint 为「题干中去掉【选项】段、空白与标点后取 SHA-256」，同指纹视为同一题；
 * 因此修改指纹算法会让历史数据判重失效，改动前需评估存量数据。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
class SimilarQuestionBank {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final NamedParameterJdbcTemplate named;

    record Point(Long id, String name) {}
    record Topics(Point primary, List<Point> related) {
        String key() {
            if (primary == null) return null;
            var ids = related.stream().map(Point::id).sorted().toList();
            return hash(primary.id() + ":" + ids);
        }
    }
    enum Format { CHOICE, FILL, WRITTEN }
    record Candidate(SimilarExerciseTemplates.Exercise exercise, Integer difficulty) {}

    /**
     * 取原题的知识点：主考点优先（题目上的 knowledge_point_id 权重最高，其次关联表 is_primary），
     * 其余作为关联考点按下标顺序返回。
     *
     * @return 题目无任何知识点时返回 primary 为 null 的 Topics，调用方需据此终止后续匹配
     */
    Topics topics(long practiceId, long questionId) {
        var points = db.query("""
                SELECT k.id,k.name,MAX(CASE WHEN k.id=q.knowledge_point_id THEN 2 WHEN k.id=kq.knowledge_id AND kq.is_primary=1 THEN 1 ELSE 0 END) primary_point
                FROM t_question q
                LEFT JOIN t_question_knowledge kq ON kq.question_id=q.id
                JOIN t_knowledge_point k ON k.id=kq.knowledge_id OR k.id=q.knowledge_point_id
                WHERE q.id=? AND q.exam_activity_id=? AND q.deleted=0
                GROUP BY k.id,k.name ORDER BY primary_point DESC,k.id
                """, (rs, row) -> new Point(rs.getLong("id"), rs.getString("name")), questionId, practiceId);
        return points.isEmpty() ? new Topics(null, List.of())
                : new Topics(points.get(0), List.copyOf(points.subList(1, points.size())));
    }

    /** 只读取校验过的题干与标准答案，不读取其他学生的作答。 */
    /**
     * 在已校验题库中找一道与考点/题型匹配、难度在 ±1 内、且该学生没做过的新题。
     *
     * <p>排序：先按难度接近程度，再按来源优先级（人工审核题优先于个人已校验题），最后按时间。
     * 会排除与原题同指纹、以及该学生已有同指纹记录的题目。</p>
     *
     * @param difficulty 原题难度，为空时直接返回 null（无法给出可靠匹配）
     * @param subject    原题学科，未识别时按原值参与匹配
     * @return 命中的题目或 null
     */
    Candidate find(PracticeAccess.Account account, Topics topics, Format type,
                                           Integer difficulty, String originalStem, String subject) {
        if (topics.primary() == null || difficulty == null) return null;
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("tenant", account.tenant(), java.sql.Types.BIGINT).addValue("student", account.user())
                .addValue("topics", topics.key()).addValue("type", type.name()).addValue("difficulty", difficulty)
                .addValue("minimum", difficulty - 1).addValue("maximum", difficulty + 1)
                .addValue("original", fingerprint(originalStem)).addValue("originalSubject", subject)
                .addValue("subject", com.ai.learning.modules.practice.SubjectRules.discipline(subject).isEmpty()
                        ? subject : com.ai.learning.modules.practice.SubjectRules.schoolSubject(subject));
        var candidates = named.query("""
                WITH bank AS (
                    SELECT id,exercise_json,stem_hash,difficulty,created_at,0 priority
                    FROM t_teacher_question_review
                    WHERE tenant_id=:tenant AND verified_at IS NOT NULL
                      AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(blueprint_json,'$.subject')),'JHighSchool_Math')=:subject AND topic_key=:topics AND question_type=:type
                      AND difficulty BETWEEN :minimum AND :maximum
                    UNION ALL
                    SELECT e.id,e.exercise_json,e.stem_hash,e.difficulty,e.created_at,1 priority
                    FROM t_similar_exercise e JOIN t_practice p ON p.id=e.practice_id
                    WHERE LOWER(p.subject) IN (LOWER(:subject), LOWER(:originalSubject)) AND e.tenant_id <=> :tenant
                      AND (:tenant IS NOT NULL OR e.student_id=:student)
                      AND e.topic_key=:topics AND e.question_type=:type AND e.verified=TRUE
                      AND e.generation_source IN ('TEMPLATE','AI') AND e.difficulty BETWEEN :minimum AND :maximum
                )
                SELECT e.exercise_json,e.difficulty FROM bank e
                WHERE e.stem_hash<>:original
                  AND NOT EXISTS (SELECT 1 FROM t_similar_exercise own WHERE own.student_id=:student AND own.stem_hash=e.stem_hash)
                ORDER BY ABS(e.difficulty-:difficulty),e.priority,e.created_at,e.id LIMIT 25
                """, params, (rs, row) -> new Candidate(read(rs.getString("exercise_json")), rs.getInt("difficulty")));
        for (var candidate : candidates) {
            var exercise = candidate.exercise();
            if (exercise != null && !sameStem(exercise.stem(), originalStem)) return candidate;
        }
        return null;
    }

    /**
     * 该学生是否已经做过同指纹的相似题，用于避免重复推送同一道题。
     */
    boolean seen(long student, String stem) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM t_similar_exercise WHERE student_id=? AND stem_hash=?)
                """, Boolean.class, student, fingerprint(stem)));
    }

    /**
     * 落库一条相似题记录，写入租户、学生、来源与指纹。
     *
     * <p>verified 决定该记录能否被后续「找同类题」复用：模板/人工确认的题才可置 true，
     * 纯 AI 生成必须为 false。id 由调用方生成（UUID），重复插入会因主键冲突失败。
     */
    void save(String id, PracticeAccess.Account account, long practiceId, long questionId,
              SimilarExerciseTemplates.Exercise exercise, Topics topics, Format type, Integer difficulty,
              String source, boolean verified) {
        try {
            db.update("""
                    INSERT INTO t_similar_exercise
                        (id,student_id,tenant_id,practice_id,question_id,exercise_json,generation_source,
                         question_type,difficulty,primary_knowledge_id,knowledge_json,topic_key,stem_hash,verified)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, id, account.user(), account.tenant(), practiceId, questionId, json.writeValueAsString(exercise),
                    source, type.name(), difficulty, topics.primary() == null ? null : topics.primary().id(),
                    json.writeValueAsString(topics), topics.key(), fingerprint(exercise.stem()), verified);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("同类题保存失败", error);
        }
    }

    private SimilarExerciseTemplates.Exercise read(String value) {
        try {
            return json.readValue(value, SimilarExerciseTemplates.Exercise.class);
        } catch (JsonProcessingException error) {
            log.warn("跳过无法解析的同类题库记录");
            return null;
        }
    }

    static boolean sameStem(String left, String right) {
        return fingerprint(left).equals(fingerprint(right));
    }

    static String fingerprint(String value) {
        return hash(Objects.toString(value, "").split("【选项】", 2)[0]
                .replaceAll("[\\s$。．]", ""));
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
