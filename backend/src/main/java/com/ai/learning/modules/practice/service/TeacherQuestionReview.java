package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.exception.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 教师审核 AI 生成题：先登记为「待审核草稿」，教师确认后才变成题库中可用（verified）的题目。
 *
 * <p>状态与可见性：草稿在 t_teacher_question_review 中以 verified_at 为空表示待审核，
 * 组卷与相似题检索只看 verified 记录，因此在确认前这些题对题库完全不可见。
 * 确认动作会校验题型、选项、难度与知识点，并写入题目蓝图；同一草稿重复确认会被拒绝。</p>
 *
 * <p>隔离约束：所有读写都带 tenant_id（由教师账号解析），一个机构确认的题不会流入其它机构；
 * 知识点检索同样限制在同学科范围内，避免跨学科挂载。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TeacherQuestionReview {
    private final PracticeAccess access;
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json;

    public record Knowledge(String id, String name, String subject) {}
    public record Draft(String type, int difficulty, Knowledge primary, List<Knowledge> related, boolean verified, String subject) {}
    public record Confirmation(String stem, String answer, String explanation, List<String> choices, String type,
                               Integer difficulty, Long primaryKnowledgeId, List<Long> relatedKnowledgeIds) {}
    private record Blueprint(String point, List<String> related, String type, int difficulty, String subject) {}
    private record Pending(String blueprint, boolean verified) {}

    /** 为 AI 题登记可校验的来源。确认前，题库查询看不到该题。 */
    String register(PracticeAccess.Account teacher, AssemblyPreview.Slot slot,
                    SimilarExerciseTemplates.Exercise exercise, int difficulty, String subject) {
        if (teacher.tenant() == null || teacher.tenant() <= 0) return null;
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO t_teacher_question_review(id,tenant_id,reviewer_id,slot_id,original_json,blueprint_json)
                VALUES(?,?,?,?,?,?)
                """, id, teacher.tenant(), teacher.user(), slot.id(), encode(exercise),
                encode(new Blueprint(slot.point(), slot.relatedPoints() == null ? List.of() : slot.relatedPoints(), slot.type(), difficulty, subject)));
        return id;
    }

    /**
     * 读取待审核草稿的校验信息：题型、难度、建议主考点、建议关联考点、学科与是否已确认。
     * <p>
     * 只读，不调用模型：题目本身由上游生成（AI 组卷/拍照识题已计费并受限流约束，不可在此循环批量调用）。
     * 知识点建议在同一学科、同机构或公共（tenant_id 为 NULL/0）范围内按别名匹配，匹配不唯一时留空由教师手选。
     *
     * @param id 草稿 ID（教师确认前生成的 reviewId）
     * @return 供确认页预填的草稿信息
     * @throws BusinessException 非教师账号，或草稿不存在、不属于当前机构/教师
     * @throws IllegalStateException 登记的校验来源 JSON 无法读取（数据损坏，不转成业务异常）
     */
    public Draft draft(UUID id) {
        var teacher = teacher();
        var pending = row(id, teacher, false);
        try {
            var blueprint = json.readValue(pending.blueprint(), Blueprint.class);
            String subject = subjectOrMath(blueprint.subject());
            var primary = suggested(teacher, blueprint.point(), subject);
            var related = new ArrayList<Knowledge>();
            for (String label : blueprint.related()) {
                var match = suggested(teacher, label, subject);
                if (match != null && (primary == null || !match.id().equals(primary.id()))
                        && related.stream().noneMatch(item -> item.id().equals(match.id()))) related.add(match);
            }
            return new Draft(blueprint.type(), blueprint.difficulty(), primary, related, pending.verified(), subject);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("校验来源无法读取", error);
        }
    }

    /**
     * 按关键字检索可选知识点，供教师确认时选择主考点与关联考点。
     * <p>
     * 只读，不写库、不调用模型。范围限定为同学科且属于本机构或公共的知识点（tenant_id 为 NULL/0），
     * 未删除；按名称子串匹配，最多返回 30 条。
     *
     * @param search  知识点名称关键字，null 视为空串（返回该学科前 30 条）
     * @param subject 学科编码，缺省按高中数学处理
     * @return 匹配到的知识点（含所属学科）
     * @throws BusinessException 非教师账号，或关键字超过 100 字
     */
    public List<Knowledge> search(String search, String subject) {
        var teacher = teacher();
        String term = search == null ? "" : search.strip();
        if (term.length() > 100) throw new BusinessException("知识点搜索文字过长");
        return db.query("""
                SELECT id,name,subject FROM t_knowledge_point
                WHERE COALESCE(deleted,0)=0 AND (tenant_id IS NULL OR tenant_id=0 OR tenant_id=?)
                  AND LOWER(subject)=LOWER(?) AND LOCATE(?,name)>0
                ORDER BY name,id LIMIT 30
                """, (rs, n) -> new Knowledge(rs.getString(1), rs.getString(2), rs.getString(3)), teacher.tenant(), SubjectRules.discipline(subjectOrMath(subject)), term);
    }

    /**
     * 教师确认草稿，把 AI 生成题正式校验入库。
     * <p>
     * 事务内以 {@code FOR UPDATE} 锁定草稿行，先校验难度（1–3）、主考点、关联考点（最多 5 个、不可重复且不与主考点相同）、
     * 知识点是否仍可用（同学科、同机构或公共），再校验题干/答案/解析长度、题型、选择题四个互异选项且答案与选项一致，
     * 含「如图/下表」等图表依赖的题干一律拒绝。校验通过后写入题目蓝图并置 verified_at，
     * 此后该题才会出现在组卷与相似题检索中。
     * <p>
     * 副作用：写库更新 t_teacher_question_review（题目 JSON、知识点、题型、难度、题干哈希与确认时间）；
     * 不调用外部模型、不消耗 AI 额度。已确认的草稿重复调用直接返回原 ID（幂等）。
     *
     * @param id      草稿 ID
     * @param command 教师确认后的题干、答案、解析、选项、题型、难度与知识点
     * @return 已确认的草稿 ID
     * @throws BusinessException 非教师账号；草稿不存在或不属于当前机构/教师；难度、知识点、题干、选项等校验不通过；
     *                           本机构已存在相同题干（唯一键冲突）
     * @throws IllegalStateException 登记的校验来源 JSON 无法读取
     */
    @Transactional
    public String confirm(UUID id, Confirmation command) {
        var teacher = teacher();
        var pending = row(id, teacher, true);
        if (pending.verified()) return id.toString();
        if (command == null || command.difficulty() == null || command.difficulty() < 1 || command.difficulty() > 3
                || command.primaryKnowledgeId() == null || command.primaryKnowledgeId() <= 0)
            throw new BusinessException("请选择主考点和有效的难度");
        var related = command.relatedKnowledgeIds() == null ? List.<Long>of() : command.relatedKnowledgeIds();
        if (related.size() > 5 || related.stream().anyMatch(value -> value == null || value <= 0 || value.equals(command.primaryKnowledgeId()))
                || new HashSet<>(related).size() != related.size())
            throw new BusinessException("关联考点最多五个，且不能与主考点重复");
        String subject;
        try {
            subject = subjectOrMath(json.readValue(pending.blueprint(), Blueprint.class).subject());
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("校验来源无法读取", error);
        }
        var ids = new ArrayList<>(related);
        ids.add(command.primaryKnowledgeId());
        var points = named.query("""
                SELECT id,name FROM t_knowledge_point WHERE id IN (:ids) AND COALESCE(deleted,0)=0
                  AND LOWER(subject)=LOWER(:subject) AND (tenant_id IS NULL OR tenant_id=0 OR tenant_id=:tenant)
                """, Map.of("ids", ids, "tenant", teacher.tenant(), "subject", SubjectRules.discipline(subject)), rs -> {
            var result = new java.util.HashMap<Long, SimilarQuestionBank.Point>();
            while (rs.next()) result.put(rs.getLong(1), new SimilarQuestionBank.Point(rs.getLong(1), rs.getString(2)));
            return result;
        });
        if (points == null || points.size() != ids.size()) throw new BusinessException("所选知识点已删除或无权使用");
        var topics = new SimilarQuestionBank.Topics(points.get(command.primaryKnowledgeId()), related.stream().map(points::get).toList());
        var type = format(command.type());
        var exercise = validatedExercise(command, type);
        try {
            db.update("""
                    UPDATE t_teacher_question_review SET exercise_json=?,knowledge_json=?,primary_knowledge_id=?,
                      topic_key=?,question_type=?,difficulty=?,stem_hash=?,verified_at=NOW(6)
                    WHERE id=? AND verified_at IS NULL
                    """, encode(exercise), encode(topics), topics.primary().id(), topics.key(), type.name(),
                    command.difficulty(), SimilarQuestionBank.fingerprint(exercise.stem()), id.toString());
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException("本机构已校验入库相同题干");
        }
        log.info("教师校验试题入库 reviewId={} teacherId={} tenantId={}", id, teacher.user(), teacher.tenant());
        return id.toString();
    }

    private static SimilarExerciseTemplates.Exercise validatedExercise(Confirmation command, SimilarQuestionBank.Format type) {
        String stem = text(command.stem(), 1800, "题干");
        String answer = text(command.answer(), 500, "答案");
        String explanation = text(command.explanation(), 2500, "解析");
        if (stem.matches("(?s).*(如图|见图|下图|上图|图中|见表|下表|上表).*"))
            throw new BusinessException("请补全题干所依赖的图表条件，当前仅支持校验文字题");
        var choices = command.choices() == null ? List.<String>of() : command.choices();
        if (type == SimilarQuestionBank.Format.CHOICE) {
            if (choices.size() != 4) throw new BusinessException("选择题必须有四个选项");
            choices = choices.stream().map(choice -> text(choice, 300, "选项")).toList();
            if (!choices.contains(answer)) throw new BusinessException("选择题答案必须与一个选项的内容一致");
            for (int i = 0; i < choices.size(); i++) {
                for (int j = i + 1; j < choices.size(); j++) {
                    if (SimilarExerciseTemplates.equivalentOptions(choices.get(i), choices.get(j)))
                        throw new BusinessException("选项重复或等价，请修改");
                }
            }
        } else if (!choices.isEmpty()) {
            throw new BusinessException("填空题和解答题无需选项");
        }
        return new SimilarExerciseTemplates.Exercise(stem, "", answer, explanation, null, choices,
                type == SimilarQuestionBank.Format.WRITTEN);
    }

    private static SimilarQuestionBank.Format format(String type) {
        if ("选择题".equals(type)) return SimilarQuestionBank.Format.CHOICE;
        if ("填空题".equals(type)) return SimilarQuestionBank.Format.FILL;
        if ("解答题".equals(type)) return SimilarQuestionBank.Format.WRITTEN;
        throw new BusinessException("请选择有效题型");
    }

    private Knowledge suggested(PracticeAccess.Account teacher, String label, String subject) {
        for (String name : AssemblyPreview.aliases(label)) {
            var results = named.query("""
                    SELECT id,name,subject FROM t_knowledge_point
                    WHERE name=:name AND LOWER(subject)=LOWER(:subject) AND COALESCE(deleted,0)=0
                      AND (tenant_id IS NULL OR tenant_id=0 OR tenant_id=:tenant)
                    LIMIT 2
                    """, Map.of("name", name, "tenant", teacher.tenant(), "subject", SubjectRules.discipline(subject)),
                    (rs, n) -> new Knowledge(rs.getString(1), rs.getString(2), rs.getString(3)));
            if (results.size() == 1) return results.get(0);
        }
        return null;
    }

    private Pending row(UUID id, PracticeAccess.Account teacher, boolean lock) {
        return db.query("""
                SELECT blueprint_json,verified_at IS NOT NULL AS verified FROM t_teacher_question_review
                WHERE id=? AND tenant_id=? AND reviewer_id=?
                """ + (lock ? " FOR UPDATE" : ""), (rs, n) -> new Pending(rs.getString(1), rs.getBoolean(2)),
                id.toString(), teacher.tenant(), teacher.user()).stream().findFirst()
                .orElseThrow(() -> new BusinessException("校验记录不存在或无权访问"));
    }

    private static String subjectOrMath(String subject) {
        return SubjectRules.schoolSubject(subject == null ? "JHighSchool_Math" : subject);
    }

    private PracticeAccess.Account teacher() {
        var account = access.current();
        if (!"TEACHER".equals(account.role()) || account.tenant() == null || account.tenant() <= 0)
            throw new BusinessException("仅教师可校验试题入库");
        return account;
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("试题序列化失败", error); }
    }

    private static String text(String value, int max, String field) {
        if (value == null || value.isBlank() || value.length() > max)
            throw new BusinessException(field + "不能为空，最多 " + max + " 字符");
        return value.strip();
    }
}
