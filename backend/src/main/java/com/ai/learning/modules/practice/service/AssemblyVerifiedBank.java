package com.ai.learning.modules.practice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
class AssemblyVerifiedBank {
    private final NamedParameterJdbcTemplate db;
    private final ObjectMapper json;

    private record Candidate(SimilarExerciseTemplates.Exercise exercise, SimilarQuestionBank.Topics topics) {}

    /** 只读同机构已校验的题干和答案，组卷预览不读取学生作答，也不跨机构共享。 */
    SimilarExerciseTemplates.Exercise find(PracticeAccess.Account account, AssemblyPreview.Slot slot,
                                          int difficulty, Set<String> excludedStems, String subject) {
        if (account.tenant() == null || account.tenant() <= 0) return null;
        var type = switch (slot.type()) {
            case "选择题" -> SimilarQuestionBank.Format.CHOICE;
            case "填空题" -> SimilarQuestionBank.Format.FILL;
            default -> SimilarQuestionBank.Format.WRITTEN;
        };
        var candidates = db.query("""
                WITH bank AS (
                    SELECT id,exercise_json,knowledge_json,primary_knowledge_id,created_at,0 priority
                    FROM t_teacher_question_review
                    WHERE tenant_id=:tenant AND verified_at IS NOT NULL
                      AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(blueprint_json, '$.subject')),'JHighSchool_Math')=:subject AND question_type=:type AND difficulty=:difficulty
                    UNION ALL
                    SELECT e.id,e.exercise_json,e.knowledge_json,e.primary_knowledge_id,e.created_at,1 priority
                    FROM t_similar_exercise e JOIN t_practice p ON p.id=e.practice_id
                    WHERE e.tenant_id=:tenant AND (p.subject=:subject OR (:subject='JHighSchool_Math' AND LOWER(p.subject) IN ('math','数学','初中数学')))
                      AND e.verified=TRUE AND e.generation_source IN ('TEMPLATE','AI')
                      AND e.question_type=:type AND e.difficulty=:difficulty
                )
                SELECT e.exercise_json,e.knowledge_json
                FROM bank e
                JOIN t_knowledge_point k ON k.id=e.primary_knowledge_id AND COALESCE(k.deleted,0)=0
                WHERE k.name IN (:primary)
                ORDER BY e.priority,e.created_at,e.id
                """, Map.of("tenant", account.tenant(), "primary", AssemblyPreview.aliases(slot.point()),
                "type", type.name(), "difficulty", difficulty, "subject", subject), (rs, row) -> decode(rs.getString(1), rs.getString(2)));
        var excluded = new HashSet<String>();
        excludedStems.forEach(stem -> excluded.add(SimilarQuestionBank.fingerprint(stem)));
        for (var candidate : candidates) {
            if (candidate == null || !matchTopics(slot, candidate.topics())) continue;
            var exercise = candidate.exercise();
            if (exercise != null && validFormat(exercise, type)
                    && !excluded.contains(SimilarQuestionBank.fingerprint(exercise.stem()))) return exercise;
        }
        return null;
    }

    private static boolean validFormat(SimilarExerciseTemplates.Exercise exercise, SimilarQuestionBank.Format type) {
        if (exercise.stem() == null || exercise.stem().isBlank() || exercise.answer() == null || exercise.answer().isBlank()
                || exercise.explanation() == null || exercise.explanation().isBlank()) return false;
        return switch (type) {
            case CHOICE -> !exercise.written() && exercise.choices().size() == 4 && new HashSet<>(exercise.choices()).size() == 4
                    && exercise.choices().contains(exercise.answer());
            case FILL -> !exercise.written() && exercise.choices().isEmpty();
            case WRITTEN -> exercise.written() && exercise.choices().isEmpty();
        };
    }

    private static boolean matchTopics(AssemblyPreview.Slot slot, SimilarQuestionBank.Topics topics) {
        return topics != null && topics.primary() != null
                && AssemblyPreview.aliases(slot.point()).contains(topics.primary().name())
                && topics.related() != null
                && coversRelated(slot.relatedPoints(), topics.related().stream().map(SimilarQuestionBank.Point::name).toList(), 0, new HashSet<>());
    }

    static boolean coversRelated(List<String> selected, List<String> labels, int index, Set<Integer> used) {
        if (selected == null || index == selected.size()) return true;
        var accepted = AssemblyPreview.aliases(selected.get(index));
        for (int i = 0; i < labels.size(); i++) {
            if (!accepted.contains(labels.get(i)) || !used.add(i)) continue;
            if (coversRelated(selected, labels, index + 1, used)) return true;
            used.remove(i);
        }
        return false;
    }

    private Candidate decode(String exercise, String topics) {
        if (exercise == null || topics == null) return null;
        try {
            return new Candidate(json.readValue(exercise, SimilarExerciseTemplates.Exercise.class),
                    json.readValue(topics, SimilarQuestionBank.Topics.class));
        } catch (JsonProcessingException error) {
            log.warn("跳过无法解析的已校验组卷题");
            return null;
        }
    }
}
