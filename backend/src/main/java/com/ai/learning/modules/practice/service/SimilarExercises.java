package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.cost.AiCostOperations;
import com.ai.learning.modules.auth.service.AuthLimits;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 学生相似题的主流程：根据原错题生成一道同类题、提交书面答案并判分。
 *
 * <p>题源优先级：已校验题库 → 参数化模板 → AI 生成（AI 会调用外部模型并消耗额度，且结果标记为未核验）。
 * 前置条件：原练习必须已有批改结果、该题存在且题干可读，否则抛业务异常。</p>
 *
 * <p>隔离与并发：仅 STUDENT 角色可用；读写 t_similar_exercise 时按 student_id + tenant_id 过滤，
 * submit 对该行加 FOR UPDATE 后写入，避免重复点击造成并发覆盖。答案长度上限 80 字，空白答案直接拒绝。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SimilarExercises {
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;
    private final PracticeService practices;
    private final PracticeAccess access;
    private final AuthLimits limits;
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final AiCostOperations costs;

    private final SimilarQuestionBank bank;
    private final SimilarQuestionAi ai;
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;

    public record Option(String key, String text) {}
    public record Prompt(String id, String stem, String hint, SimilarExerciseTemplates.Shape shape, List<Option> options, boolean written, String sourceTitle, Integer sourceQuestionNo) {}
    public record Result(boolean correct, String submitted, String answer, String explanation, List<String> steps, String correctOption) {}
    private record Stored(String exercise, String submitted) {}

    /**
     * 为原练习中的某道题生成一道同类题，并登记到 t_similar_exercise。
     * <p>
     * 题源优先级：已校验题库 → 参数化模板 → AI 生成。走到 AI 时会调用外部模型、占用机构 AI 额度，
     * 结果在库中标记为未核验（source = AI，仅模板/题库来源视为可信）；此外还受 5 次 / 300 秒 / 用户的限流约束，
     * 且每次都会经套餐占用与成本记录，前端不要循环批量调用。
     * <p>
     * 前置条件：仅 STUDENT 角色；原练习需已批改完成且该题有批改结果、题干非空、已关联知识点、学科在开放列表内。
     * 副作用：写库新增同类题记录（含题目 JSON 与来源），并消耗一次套餐功能额度。
     *
     * @param practiceId 原练习 ID
     * @param questionId 原题目 ID
     * @return 同类题题面（题干、提示、图形、选项、是否书面题与来源试卷信息）
     * @throws BusinessException 非学生账号；无权查看原练习；原练习未完成；原题不存在或题干缺失；
     *                           原题未关联知识点；学科未开放；生成结果与原题或已练习题重复；已生成过该变式；
     *                           题型不支持或触发限流
     */
    public Prompt generate(long practiceId, long questionId) {
        var account = requireStudent();
        var practice = practices.getById(practiceId);
        if (!access.canRead(account, practice)) throw new BusinessException("无权查看原练习");
        var detail = practices.getResultDetail(practiceId);
        if (detail == null) throw new BusinessException("请先完成原练习");
        var question = detail.getQuestions().stream().filter(item -> String.valueOf(questionId).equals(item.getQuestionId()))
                .findFirst().orElseThrow(() -> new BusinessException("原练习中没有该题的作答结果"));
        String original = question.getContent();
        if (original == null || original.isBlank()) throw new BusinessException("原题题干缺失");
        var topics = bank.topics(practiceId, questionId);
        if (topics.primary() == null)
            throw new BusinessException("原题尚未关联知识点，请先补全原题知识点");
        var labels = java.util.stream.Stream.concat(java.util.stream.Stream.of(topics.primary()), topics.related().stream())
                .map(SimilarQuestionBank.Point::name).toList();
        String subject = practice.getSubject();
        subjects.requireOpen(subject);
        String kind = "Math".equals(SubjectRules.discipline(subject)) ? templateKind(original, labels) : null;
        var format = Byte.valueOf((byte) 5).equals(question.getType()) && !hasChoiceMarkers(original)
                ? SimilarQuestionBank.Format.WRITTEN
                : singleChoice(question.getType(), original) ? SimilarQuestionBank.Format.CHOICE : SimilarQuestionBank.Format.FILL;
        Integer difficulty = question.getDifficulty() == null ? null : question.getDifficulty().intValue();
        limits.check("similar-exercise", account.user().toString(), 5, 300);
        String title = Objects.toString(practice.getTitle(), "试卷");
        return costs.record("SIMILAR", account.user(), account.tenant(), Long.toString(practiceId),
                title + " · 第 " + question.getQuestionNo() + " 题",
                () -> packageUsage.use(account.user(), account.role(), com.ai.learning.modules.billing.PackageBenefits.Feature.SIMILAR,
                        () -> generateQuestion(account, practiceId, questionId, original, kind, format, title,
                                question.getQuestionNo(), topics, difficulty, labels, subject), result -> true), result -> false);
    }

    private static String templateKind(String original, List<String> labels) {
        try {
            return supportedKind(original, labels);
        } catch (BusinessException unsupported) {
            return null;
        }
    }

    private Prompt generateQuestion(PracticeAccess.Account account, long practiceId, long questionId, String original,
                                    String kind, SimilarQuestionBank.Format format, String title, Integer questionNo,
                                    SimilarQuestionBank.Topics topics, Integer difficulty, List<String> labels, String subject) {
        String source = "BANK";
        var candidate = bank.find(account, topics, format, difficulty, original, subject);
        if (candidate == null) {
            source = "TEMPLATE";
            candidate = localVariant(account.user(), original, kind, format, labels, difficulty);
        }
        if (candidate == null) {
            source = "AI";
            costs.generationSource(source);
            capacity.reserveAiRequest(account.tenant());
            candidate = new SimilarQuestionBank.Candidate(ai.generate(original, labels, format, difficulty, subject), difficulty);
        }
        var exercise = candidate.exercise();
        if (SimilarQuestionBank.sameStem(original, exercise.stem()) || bank.seen(account.user(), exercise.stem()))
            throw new BusinessException("本次生成与原题或已练习题重复，请重试");
        costs.generationSource(source);
        String id = UUID.randomUUID().toString();
        try {
            bank.save(id, account, practiceId, questionId, exercise, topics, format, candidate.difficulty(), source, !"AI".equals(source));
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new BusinessException("已生成过该变式，请重试");
        }
        var shape = exercise.shape();
        var choices = exercise.choices();
        return new Prompt(id, exercise.stem(), exercise.hint(), shape == null ? null
                : new SimilarExerciseTemplates.Shape(shape.type(), shape.points(), shape.lengthA(), shape.lengthB(), List.of()),
                java.util.stream.IntStream.range(0, exercise.choices().size())
                        .mapToObj(index -> new Option(choiceKey(index), choices.get(index))).toList(),
                exercise.written(), title, questionNo);
    }

    /** 模板只有在覆盖原题考点且题型适配时才可进入可复用题库。 */
    private SimilarQuestionBank.Candidate localVariant(long student, String original, String kind,
                                                           SimilarQuestionBank.Format format, List<String> labels,
                                                           Integer difficulty) {
        if (kind == null || !templateCovers(kind, labels)) return null;
        int templateDifficulty = List.of("PARALLELOGRAM_PROOF", "STATISTICS_COMPARISON").contains(kind) ? 2 : 1;
        if (difficulty != null && Math.abs(difficulty - templateDifficulty) > 1) return null;
        boolean written = format == SimilarQuestionBank.Format.WRITTEN;
        if (!written && List.of("PARALLELOGRAM_PROOF", "STATISTICS_COMPARISON", "LINEAR_WORD").contains(kind)) return null;
        int start = java.util.concurrent.ThreadLocalRandom.current().nextInt(240);
        for (int offset = 0; offset < 48; offset++) {
            SimilarExerciseTemplates.Exercise exercise;
            try {
                exercise = SimilarExerciseTemplates.variant(kind, start + offset, format == SimilarQuestionBank.Format.CHOICE);
            } catch (IllegalArgumentException invalidParameters) {
                continue;
            }
            if (written) {
                String stem = exercise.stem().contains("写出") ? exercise.stem() : exercise.stem() + "请写出完整解题过程。";
                exercise = new SimilarExerciseTemplates.Exercise(stem, "", exercise.answer(), exercise.explanation(),
                        exercise.shape(), List.of(), true);
            }
            if (!SimilarQuestionBank.sameStem(original, exercise.stem()) && !bank.seen(student, exercise.stem()))
                return new SimilarQuestionBank.Candidate(exercise, templateDifficulty);
        }
        return null;
    }

    private static boolean templateCovers(String kind, List<String> topics) {
        return topics.stream().allMatch(point -> AssemblyPreview.covers(kind, point) || switch (kind) {
            case "ZERO_POWER" -> point.equals("零指数幂");
            case "SIGNED_SUM" -> List.of("有理数加法", "有理数的加法").contains(point);
            case "ARITHMETIC" -> List.of("有理数混合运算", "有理数的混合运算", "四则混合运算").contains(point);
            case "LINEAR" -> List.of("一元一次方程", "一元一次方程的解法", "解一元一次方程").contains(point);
            case "LINEAR_WORD" -> point.equals("一元一次方程的应用");
            case "FRACTION" -> List.of("分数加法", "异分母分数加法").contains(point);
            case "RIGHT_TRIANGLE" -> point.equals("勾股定理");
            case "MIDSEGMENT" -> point.equals("三角形中位线");
            case "CIRCLE" -> point.equals("圆的周长");
            case "RECTANGLE_TRANSLATION" -> List.of("矩形对角线交点坐标", "图形平移与坐标变化").contains(point);
            case "STATISTICS_COMPARISON" -> List.of("中位数", "众数", "方差比较", "统计决策").contains(point);
            case "PARALLELOGRAM_PROOF" -> List.of("尺规作图", "平行四边形性质", "全等三角形判定").contains(point);
            default -> false;
        });
    }

    /**
     * 提交同类题的书面答案并返回判分结果。
     * <p>
     * 并发与幂等：读取该题时加 {@code FOR UPDATE}，锁定后再写入，避免连点造成覆盖；
     * 只有首次提交才落库，重复提交返回第一次的答案与原判分结果（不覆盖）。
     * <p>
     * 副作用：首次提交时写库更新 t_similar_exercise.submitted_answer；不调用外部模型、不消耗额度。
     * 解答题（书面题）不走本方法，需上传照片走手写批改。
     *
     * @param id     同类题 ID
     * @param answer 学生答案，1–80 字；选择题须为 A–D 单字母
     * @return 是否正确、提交内容、标准答案、解析、解题步骤与正确选项
     * @throws BusinessException 非学生账号；答案为空或超长；题目不存在或无权访问；该题为解答题；
     *                           选项答案不是 A–D 或无法解析
     */
    @Transactional
    public Result submit(UUID id, String answer) {
        var account = requireStudent();
        if (answer == null || answer.isBlank() || answer.length() > 80) throw new BusinessException("请输入答案");
        var saved = db.query("""
                SELECT exercise_json,submitted_answer FROM t_similar_exercise
                WHERE id=? AND student_id=? AND tenant_id <=> ? FOR UPDATE
                """, (rs, i) -> new Stored(rs.getString(1), rs.getString(2)), id.toString(), account.user(), account.tenant())
                .stream().findFirst().orElseThrow(() -> new BusinessException("同类题不存在或无权访问"));
        try {
            var exercise = json.readValue(saved.exercise(), SimilarExerciseTemplates.Exercise.class);
            if (exercise.written()) throw new BusinessException("请上传解题过程照片");
            String submitted = saved.submitted() == null ? answer.strip() : saved.submitted();
            String correctOption = null;
            boolean correct;
            if (exercise.choices().isEmpty()) {
                correct = SimilarExerciseTemplates.matchesFillAnswer(submitted, exercise.answer());
            } else {
                if (!submitted.matches("[A-D]")) throw new IllegalArgumentException("请选择一个答案");
                correctOption = choiceKey(exercise.choices().indexOf(exercise.answer()));
                correct = correctOption.equals(submitted);
            }
            if (saved.submitted() == null)
                db.update("UPDATE t_similar_exercise SET submitted_answer=? WHERE id=?", submitted, id.toString());
            var steps = exercise.shape() == null ? List.<String>of() : exercise.shape().steps();
            return new Result(correct, submitted, exercise.answer(),
                    exercise.explanation(), steps, correctOption);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("同类题读取失败", e);
        }
    }

    private PracticeAccess.Account requireStudent() {
        var account = access.current();
        if (!Objects.equals("STUDENT", account.role())) throw new BusinessException("仅学生可使用同类题练习");
        return account;
    }

    private static String choiceKey(int index) {
        return String.valueOf((char) ('A' + index));
    }

    static boolean singleChoice(Byte type, String original) {
        if (Byte.valueOf((byte) 1).equals(type)) return true;
        if (Byte.valueOf((byte) 2).equals(type) || Byte.valueOf((byte) 3).equals(type))
            throw new BusinessException("该题型暂不支持生成同类题");
        if (hasChoiceMarkers(original)) return true;
        if (Byte.valueOf((byte) 4).equals(type)) return false;
        throw new BusinessException("该题型暂不支持生成同类题");
    }

    private static boolean hasChoiceMarkers(String original) {
        return original.replace('$', ' ').matches("(?s).*\\bA\\s*[.．、:：].*\\bB\\s*[.．、:：].*"
                + "\\bC\\s*[.．、:：].*\\bD\\s*[.．、:：].*");
    }

    static String supportedKind(String original, List<String> topics) {
        if (topics.containsAll(List.of("中位数", "众数", "方差比较", "统计决策")) && original.contains("理由"))
            return "STATISTICS_COMPARISON";
        if (topics.contains("有理数加法") && original.contains("气温") && original.contains("升高")) return "SIGNED_SUM";
        if (topics.contains("零指数幂") && original.contains("计算")) return "ZERO_POWER";
        if (topics.contains("矩形对角线交点坐标") && topics.contains("图形平移与坐标变化")
                && original.contains("向左平移")) return "RECTANGLE_TRANSLATION";
        if (topics.contains("尺规作图") && topics.contains("平行四边形性质")
                && topics.contains("全等三角形判定") && original.contains("证明")) return "PARALLELOGRAM_PROOF";
        if (topics.contains("一元一次方程的应用") && original.contains("倍") && original.contains("长度"))
            return "LINEAR_WORD";
        if (topics.stream().anyMatch(topic -> topic.contains("的应用") || topic.contains("分式方程")
                || topic.contains("二次方程") || topic.contains("轴对称") || topic.contains("角平分线")
                || topic.contains("三角函数") || topic.contains("弧长")))
            throw new BusinessException("该题包含首版尚不支持的知识点，暂不能生成同类题");
        if (original.contains("圆") && original.matches("(?s).*(周长|周界).*")) return "CIRCLE";
        if (original.matches("(?s).*(中位线|中点.*中点).*") && (original.contains("三角形") || original.contains("△") || original.contains("\\triangle"))) return "MIDSEGMENT";
        if (original.matches("(?s).*(勾股|直角三角形).*求.{0,12}斜边.*")) return "RIGHT_TRIANGLE";
        if (original.matches("(?s).*(三角形|平行四边形|菱形|圆|如图|证明).*"))
            throw new BusinessException("这一几何题暂不在同类题支持范围内");
        if (original.matches("(?s).*(方程|[0-9]x\\s*[+−=-]).*") && !original.matches("(?s).*(二次|根号|不等式).*")) return "LINEAR";
        if (original.matches("(?s).*(分数|\\\\frac|[0-9]\\s*/\\s*[0-9]).*")) return "FRACTION";
        if (original.matches("(?s).*(计算|[0-9]\\s*[+×÷*−]\\s*[0-9]).*")
                && !original.matches("(?s).*(根号|平方根|函数|不等式|方程|化简|百分比).*")) return "ARITHMETIC";
        throw new BusinessException("该题暂未匹配到可校验的同类题型");
    }
}
