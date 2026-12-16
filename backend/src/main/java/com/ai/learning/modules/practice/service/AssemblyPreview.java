package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.cost.AiCostOperations;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 教师组卷预览：按请求的槽位（题位：题型、难度、主考点、关联考点）逐题挑选，返回可直接落草稿的题目清单。
 *
 * <p>选题顺序与代价：优先人工审核过的组卷题（AssemblyVerifiedBank），其次参数化模板，最后才调用 AI 兜底
 * （AssemblyAiQuestions，受限流与 4 分钟预算约束，且会消耗套餐与机构 AI 额度）。补齐失败的槽位
 * 以 origin = MISSING 返回并附带 issue 原因，不会让整个预览失败。</p>
 *
 * <p>边界：预览本身只读，不写组卷草稿、不写题库；AI 生成的题目只有 origin = AI 且带 reviewId，
 * 必须先经 TeacherQuestionReview 确认才能真正入库。租户与学科口径取自当前账号，跨机构不会互相取题。</p>
 */
@Service
@RequiredArgsConstructor
public class AssemblyPreview {
    private static final List<String> TYPES = List.of("选择题", "填空题", "解答题");
    private static final List<String> LEVELS = List.of("基础", "进阶", "拓展");
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;
    private final PracticeAccess access;
    private final JdbcTemplate db;
    private final GradingFields grading;
    private final AssemblyAiQuestions aiQuestions;
    private final AiCostOperations costs;
    private final AssemblyVerifiedBank bank;
    private final TeacherQuestionReview review;
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;

    public record Slot(int id, String type, String difficulty, String point, List<String> relatedPoints) {
        public Slot(int id, String type, String difficulty, String point) {
            this(id, type, difficulty, point, List.of());
        }

        List<String> points() {
            var all = new ArrayList<String>();
            all.add(point);
            if (relatedPoints != null) all.addAll(relatedPoints);
            return all;
        }
    }
    public record Request(List<Slot> slots, List<String> excludedStems, List<String> usedSources, int revision, String subject) {
        public Request(List<Slot> slots, List<String> excludedStems, List<String> usedSources, int revision) {
            this(slots, excludedStems, usedSources, revision, null);
        }
    }
    public record Source(String practiceId, String questionId, String title, int questionNo) {}
    public enum Origin { BANK, TEMPLATE, AI, MISSING }
    public record Item(int id, Source source, SimilarExerciseTemplates.Exercise exercise, String issue,
                       boolean aiGenerated, Origin origin, String reviewId) {
        public Item(int id, Source source, SimilarExerciseTemplates.Exercise exercise, String issue) {
            this(id, source, exercise, issue, false, exercise == null ? Origin.MISSING : Origin.TEMPLATE, null);
        }
    }
    private record Reference(Source source, int type, Integer difficulty, String stem, String primary, List<String> topics) {}

    /**
     * 按请求的题位逐题选题，返回可直接落组卷草稿的题目清单。
     * <p>
     * 题源优先级：已校验组卷题 → 参数化模板 → AI 生成。只有走到 AI 兜底时才调用外部模型，
     * 该步会占用机构 AI 额度（capacity.reserveAiRequest）并受流式/超时预算约束，因此前端不要频繁重试。
     * 补齐失败的题位以 origin = MISSING 返回并带 issue 原因，不会让整个预览失败。
     * <p>
     * 副作用：预览本身不写组卷草稿、不写题库；但 AI 生成的题会登记一条待审核记录（reviewId），
     * 必须先经 TeacherQuestionReview 确认才能入库；同时会记录 AI 成本明细并占用/结算套餐功能额度（ASSEMBLY）。
     *
     * @param request 题位清单（题型/难度/主考点/关联考点）、排除题干、已用题源、修订号与学科
     * @return 与题位一一对应的选题结果
     * @throws BusinessException 非教师账号；请求为空、题位超量或字段非法；学科未开放；套餐额度不足或限流
     */
    public List<Item> preview(Request request) {
        var account = access.current();
        if (!"TEACHER".equals(account.role())) throw new BusinessException("仅教师可使用组卷预览");
        if (request == null || request.slots() == null || request.slots().isEmpty() || request.slots().size() > 100
                || oversized(request.excludedStems()) || oversized(request.usedSources())
                || request.revision() < 0 || request.revision() > 10000)
            throw new BusinessException("组卷预览请求不完整或超过题量限制");
        String subject = SubjectRules.schoolSubject(request.subject() == null ? "JHighSchool_Math" : request.subject());
        subjects.requireOpen(subject);
        var ids = new HashSet<Integer>();
        for (Slot slot : request.slots()) {
            if (slot == null || slot.id() < 1 || !ids.add(slot.id()) || slot.type() == null || slot.difficulty() == null
                    || !TYPES.contains(slot.type()) || !LEVELS.contains(slot.difficulty())
                    || (slot.relatedPoints() != null && slot.relatedPoints().size() > 5)
                    || slot.points().stream().anyMatch(point -> point == null || point.isBlank() || point.length() > 200)
                    || new HashSet<>(slot.points()).size() != slot.points().size())
                throw new BusinessException("请检查蓝图的题型、难度和考点");
        }

        return costs.record("ASSEMBLY", account.user(), account.tenant(), null,
                "组卷预览（" + request.slots().size() + " 题位）",
                () -> {
                    var items = packageUsage.use(account.user(), account.role(),
                            com.ai.learning.modules.billing.PackageBenefits.Feature.ASSEMBLY, () -> buildPreview(request, account, subject),
                            generated -> generated.stream().allMatch(item -> item.exercise() != null));
                    costs.assemblySlots(items.stream().map(item -> new AiCostOperations.AssemblySlot(
                            item.id(), item.origin().name())).toList());
                    return items;
                }, items -> items.stream().anyMatch(item -> item.exercise() == null));
    }

    private List<Item> buildPreview(Request request, PracticeAccess.Account account, String subject) {
        boolean math = "Math".equals(SubjectRules.discipline(subject));
        List<Reference> pool = null;
        var excluded = new HashSet<String>();
        if (request.excludedStems() != null) excluded.addAll(request.excludedStems());
        var used = new HashSet<String>();
        if (request.usedSources() != null) used.addAll(request.usedSources());
        var results = new ArrayList<Item>();
        for (Slot slot : request.slots()) {
            var verified = bank.find(account, slot, LEVELS.indexOf(slot.difficulty()) + 1, excluded, subject);
            if (verified == null && pool == null) pool = math ? references(account, subject) : List.of();
            Item result = verified != null ? new Item(slot.id(), null, verified, null, false, Origin.BANK, null)
                    : pool.isEmpty() ? missing(slot, "没有命中已校验题库，当前账号也没有可用参考题。")
                    : match(slot, pool, excluded, used, request.revision());
            if (math && result.exercise() == null) result = fallback(slot, result.issue(), excluded, request.revision());
            results.add(result);
            if (result.exercise() != null) {
                if (result.source() != null) used.add(result.source().questionId());
                excluded.add(result.exercise().stem());
            }
        }
        var missingIds = results.stream().filter(item -> item.exercise() == null).map(Item::id).collect(java.util.stream.Collectors.toSet());
        if (missingIds.isEmpty()) return results;
        var missingSlots = request.slots().stream().filter(slot -> missingIds.contains(slot.id())).toList();
        capacity.reserveAiRequest(account.tenant());
        var generated = aiQuestions.generate(account.user().toString(), missingSlots, excluded, subject);
        var slotsById = missingSlots.stream().collect(java.util.stream.Collectors.toMap(Slot::id, slot -> slot));
        return results.stream().map(item -> {
            if (!missingIds.contains(item.id())) return item;
            var exercise = generated.get(item.id());
            return exercise == null
                    ? new Item(item.id(), null, null, item.issue() + " AI 暂未返回符合要求的题目，可单题重试。")
                    : new Item(item.id(), null, exercise, null, true, Origin.AI, registerReview(account, slotsById.get(item.id()), exercise, subject));
        }).toList();
    }

    private String registerReview(PracticeAccess.Account account, Slot slot, SimilarExerciseTemplates.Exercise exercise, String subject) {
        return review.register(account, slot, exercise, LEVELS.indexOf(slot.difficulty()) + 1, subject);
    }

    private static boolean oversized(List<String> values) {
        return values != null && (values.size() > 101 || values.stream().anyMatch(value -> value == null || value.length() > 1800));
    }

    private List<Reference> references(PracticeAccess.Account account, String subject) {
        var codes = access.recordStudentCodes(account, null);
        var params = new java.util.HashMap<String,Object>();
        params.put("tenant", account.tenant());
        params.put("subject", subject);
        params.put("codes", codes);
        params.put("user", account.user());
        return new NamedParameterJdbcTemplate(db).query("""
                SELECT p.id, p.title, q.id question_id, q.question_no, q.type, q.difficulty,
                       q.content, a.knowledge_points, k.name AS topic_name
                FROM t_practice p
                JOIN t_question q ON q.exam_activity_id=p.id AND COALESCE(q.deleted,0)=0
                JOIN t_student_answer a ON a.exam_activity_id=p.id AND a.question_id=q.id AND a.student_code=p.student_code
                LEFT JOIN t_knowledge_point k ON k.id=q.knowledge_point_id
                WHERE p.tenant_id <=> :tenant AND (p.subject=:subject OR (:subject='JHighSchool_Math' AND LOWER(p.subject) IN ('math','数学','初中数学'))) AND COALESCE(p.deleted,0)=0 AND p.status=2
                  AND p.finish_time IS NOT NULL
                  AND (p.student_code IN (:codes) OR (p.user_id=:user AND EXISTS (
                       SELECT 1 FROM t_user u WHERE u.id=:user AND u.user_no=p.student_code AND u.deleted=0)))
                  AND q.content IS NOT NULL AND NULLIF(TRIM(q.answer),'') IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM t_similar_written_review rw WHERE rw.graded_practice_id=p.id)
                ORDER BY p.finish_time DESC, p.id DESC, q.question_no ASC
                LIMIT 1500
                """, params, (rs, index) -> {
            var source = new Source(rs.getString("id"), rs.getString("question_id"),
                    rs.getString("title"), rs.getInt("question_no"));
            var topics = new ArrayList<>(grading.points(rs.getString("knowledge_points")).stream().map(point -> point.name()).toList());
            String primary = rs.getString("topic_name");
            if (primary != null && !primary.isBlank()) topics.add(primary);
            return new Reference(source, rs.getInt("type"), rs.getObject("difficulty", Integer.class),
                    rs.getString("content"), primary, topics);
        });
    }

    private Item match(Slot slot, List<Reference> pool, Set<String> excluded, Set<String> used, int revision) {
        var primary = aliases(slot.point());
        var byTopic = pool.stream().filter(ref -> primary.contains(ref.primary())
                && AssemblyVerifiedBank.coversRelated(slot.relatedPoints(),
                        ref.topics().stream().filter(topic -> !primary.contains(topic)).distinct().toList(),
                        0, new HashSet<>())).toList();
        if (byTopic.isEmpty()) return missing(slot, slot.points().size() == 1
                ? "在可读取的已批改试卷中未找到该考点的参考题。"
                : "在可读取的已批改试卷中未找到同时覆盖这些考点的参考题。");
        var byType = byTopic.stream().filter(ref -> slot.type().equals(type(ref))).toList();
        if (byType.isEmpty()) return missing(slot, "有考点相符的原题，缺少指定题型。");
        var byLevel = byType.stream().filter(ref -> Integer.valueOf(LEVELS.indexOf(slot.difficulty()) + 1).equals(ref.difficulty())).toList();
        if (byLevel.isEmpty()) return missing(slot, "有考点和题型相符的原题，缺少指定难度。");
        var ordered = byLevel.stream().sorted(java.util.Comparator.comparing(ref -> used.contains(ref.source().questionId()))).toList();
        for (Reference ref : ordered) {
            String kind;
            try {
                kind = SimilarExercises.supportedKind(ref.stem(), ref.topics());
            } catch (BusinessException e) {
                continue;
            }
            if (!templateKinds(slot).contains(kind) || !slot.points().stream().allMatch(point -> covers(kind, point))) continue;
            for (int i = 0; i < 18; i++) {
                int variant = revision + slot.id() + i;
                SimilarExerciseTemplates.Exercise exercise;
                try {
                    exercise = templateVariant(slot, kind, variant);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (!excluded.contains(exercise.stem()) && !ref.stem().equals(exercise.stem()))
                    return new Item(slot.id(), ref.source(), exercise, null);
            }
        }
        return missing(slot, "找到候选原题，但当前没有能保留考点并校验答案的可用变式。");
    }

    private static final List<String> BASIC_TEMPLATES = List.of("TRIANGLE_SIDES", "TRIANGLE_ANGLES", "TRIANGLE_EXTERIOR",
            "SIGNED_SUM", "ARITHMETIC", "ZERO_POWER", "LINEAR", "RIGHT_TRIANGLE", "MIDSEGMENT", "RECTANGLE_TRANSLATION");
    private static final List<String> INTERMEDIATE_TEMPLATES = List.of("STATISTICS_COMPARISON", "PARALLELOGRAM_PROOF");

    static Item fallback(Slot slot, String reason, Set<String> excluded, int revision) {
        for (String kind : templateKinds(slot)) {
            if (!slot.points().stream().allMatch(point -> covers(kind, point))) continue;
            for (int offset = 0; offset < 24; offset++) {
                try {
                    var exercise = templateVariant(slot, kind, revision + slot.id() + offset);
                    if (!excluded.contains(exercise.stem())) return new Item(slot.id(), null, exercise, null);
                } catch (IllegalArgumentException ignored) {
                    // 参数不成立或选项不互异时继续尝试其他参数。
                }
            }
        }
        return missing(slot, reason + "当前也没有同时满足所选考点、题型和难度的可用校验模板。");
    }

    private static List<String> templateKinds(Slot slot) {
        return switch (slot.difficulty()) {
            case "基础" -> BASIC_TEMPLATES;
            case "进阶" -> slot.type().equals("解答题") ? INTERMEDIATE_TEMPLATES : List.of();
            default -> List.of();
        };
    }

    private static SimilarExerciseTemplates.Exercise templateVariant(Slot slot, String kind, int index) {
        var exercise = SimilarExerciseTemplates.variant(kind, index, slot.type().equals("选择题"));
        if (!slot.type().equals("解答题")) return exercise;
        String stem = exercise.stem().contains("写出") ? exercise.stem() : exercise.stem() + "请写出解题过程。";
        return new SimilarExerciseTemplates.Exercise(stem, exercise.hint(), exercise.answer(),
                exercise.explanation(), exercise.shape(), List.of(), true);
    }

    private static Item missing(Slot slot, String issue) {
        return new Item(slot.id(), null, null, issue);
    }

    private static String type(Reference ref) {
        // An explicit multipart reasoning prompt overrides inaccurate OCR type tags.
        if (ref.topics().contains("统计决策") && ref.stem().contains("理由")) return "解答题";
        try {
            if (SimilarExercises.singleChoice((byte) ref.type(), ref.stem())) return "选择题";
        } catch (BusinessException e) {
            return ref.type() == 5 ? "解答题" : "";
        }
        return "填空题";
    }

    private static final Map<String,List<String>> POINT_ALIASES = Map.ofEntries(
            Map.entry("同号与异号有理数相加", List.of("有理数加法")),
            Map.entry("有理数混合运算顺序", List.of("有理数混合运算", "运算顺序")),
            Map.entry("非零底数的零指数幂", List.of("零指数幂")),
            Map.entry("系数化为 1 与检验", List.of("一元一次方程的解法")),
            Map.entry("已知直角三角形两边求第三边", List.of("勾股定理")),
            Map.entry("三角形中位线定理及其应用", List.of("三角形中位线", "中位线定理")),
            Map.entry("图形平移后的坐标", List.of("图形平移与坐标变化")),
            Map.entry("从有序数据求中位数", List.of("中位数")),
            Map.entry("众数及其可能不唯一", List.of("众数")),
            Map.entry("用方差比较稳定性", List.of("方差比较")),
            Map.entry("结合集中趋势与离散程度做决策", List.of("统计决策")),
            Map.entry("两角及其夹边对应相等（ASA）", List.of("全等三角形判定"))
    );

    static List<String> aliases(String point) {
        var labels = new ArrayList<>(POINT_ALIASES.getOrDefault(point, List.of()));
        labels.add(point);
        return labels;
    }

    static boolean covers(String kind, String point) {
        return switch (kind) {
            case "TRIANGLE_SIDES" -> point.equals("三边关系与第三边取值范围");
            case "TRIANGLE_ANGLES" -> point.equals("内角和定理与缺角计算");
            case "TRIANGLE_EXTERIOR" -> point.equals("外角等于与它不相邻的两个内角之和");
            case "SIGNED_SUM" -> point.equals("同号与异号有理数相加");
            case "ARITHMETIC" -> point.equals("有理数混合运算顺序");
            case "ZERO_POWER" -> point.equals("非零底数的零指数幂");
            case "LINEAR" -> point.equals("系数化为 1 与检验");
            case "RIGHT_TRIANGLE" -> point.equals("已知直角三角形两边求第三边");
            case "MIDSEGMENT" -> point.equals("三角形中位线定理及其应用");
            case "RECTANGLE_TRANSLATION" -> point.equals("图形平移后的坐标");
            case "STATISTICS_COMPARISON" -> List.of("从有序数据求中位数", "众数及其可能不唯一",
                    "用方差比较稳定性", "结合集中趋势与离散程度做决策").contains(point);
            case "PARALLELOGRAM_PROOF" -> point.equals("两角及其夹边对应相等（ASA）");
            default -> false;
        };
    }

}
