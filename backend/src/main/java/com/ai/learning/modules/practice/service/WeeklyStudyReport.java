package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.english.dto.EnglishProfile;
import com.ai.learning.modules.english.service.EnglishProfileService;
import com.ai.learning.modules.practice.dto.LevelProfile;
import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 学情报告（周报 / 月报 / 季报）的编排入口。
 *
 * <p>职责边界：本类只负责「周期边界计算 + 数据装配」，取数交给
 * {@link WeeklyStudyQueries}，统计口径交给 {@link WeeklyStudyMetrics}。
 * 所有对外返回类型（record）仍定义在本类，位置不变，调用方无需改动。</p>
 *
 * <p>数据来源为批改结果（t_student_answer）与练习（t_practice），
 * 学生归属统一走 {@link LearningHistory#SCOPE}，与错题集、学习历史保持同一口径。</p>
 */
@Service
public class WeeklyStudyReport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 错因编号到固定标签的映射，与前端错因选择项一致。 */
    private static final Map<Integer, String> CAUSES = Map.of(
            1, "知识点缺失", 2, "计算失误", 3, "审题不清", 4, "概念混淆", 5, "解题策略不当", 6, "其他");

    /** 无法归类时的占位标签，统计时单列，不计入任何具体错因。 */
    static final String UNCLASSIFIED = "未归类";

    /** 错因固定标签，批改时写在 error_reason 开头。 */
    static final List<String> REASON_TAGS = List.of("计算错误", "概念不清", "步骤缺失", "审题错误", "未作答");

    private static final Pattern REASON_TAG = Pattern.compile("^【([^】]{2,6})】");

    /** 阶段目标正确率，暂不开放配置。 */
    static final int TARGET_RATE = 80;

    /** 班均最少参与人数，低于该值视为样本不足，不计算班均。 */
    static final int MIN_CLASS_STUDENTS = 3;

    private final EnglishProfileService english;
    private final SubjectLevelProfileService levels;
    private final WeeklyStudyQueries queries;
    private final WeeklyStudyMetrics metrics;
    private final KnowledgeMasteryReport knowledge;

    /**
     * 显式构造器：保持原有五参签名不变（测试与 Spring 注入都依赖它），
     * 取数层与统计层由本构造器内部装配，不引入新的 Bean 依赖。
     */
    public WeeklyStudyReport(JdbcTemplate db, GradingFields fields, MasterySettings mastery,
                             EnglishProfileService english, SubjectLevelProfileService levels) {
        this.english = english;
        this.levels = levels;
        this.queries = new WeeklyStudyQueries(db, fields);
        this.metrics = new WeeklyStudyMetrics();
        this.knowledge = new KnowledgeMasteryReport(mastery, metrics);
    }

    /** 报告统计周期起止：from 为周期首日，to 为不晚于今天的实际截止日，last 为该周期自然末日。 */
    public record Span(LocalDate from, LocalDate to, LocalDate last) {}

    /**
     * 报告周期的起止计算，学情报告与家长回执共用同一口径。
     * 周报取自然周一至周日，月报取自然月，季报取自然季；结束日不超过今天。
     */
    public static Span span(String period, LocalDate requested) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate date = requested == null ? today : requested;
        if (date.isAfter(today)) throw new BusinessException("请选择今天或更早的日期");
        LocalDate start = switch (period) {
            case "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "month" -> date.withDayOfMonth(1);
            case "quarter" -> date.withMonth((date.getMonthValue() - 1) / 3 * 3 + 1).withDayOfMonth(1);
            default -> throw new BusinessException("统计周期必须为周、月或季度");
        };
        LocalDate next = switch (period) {
            case "month" -> start.plusMonths(1);
            case "quarter" -> start.plusMonths(3);
            default -> start.plusWeeks(1);
        };
        LocalDate last = next.minusDays(1);
        return new Span(start, last.isAfter(today) ? today : last, last);
    }

    /** 回执周期标识：起始日|结束日|周期，例如 2026-12-01|2026-12-15|month。 */
    public static String periodKey(String period, LocalDate requested) {
        Span span = span(period, requested);
        return span.from() + "|" + span.to() + "|" + period;
    }

    /** 题目证据：报告里所有「可点开到原题」的引用都走这个结构。 */
    public record Evidence(String practiceId, String questionId, String questionNo, String title,
                           @com.fasterxml.jackson.annotation.JsonIgnore String original,
                           @com.fasterxml.jackson.annotation.JsonIgnore String errorReason) {}

    /** 周期汇总：试卷数、有结果试卷数、已批改/正确/错误/空白/未判定题数。 */
    public record Period(LocalDate from, LocalDate to, int papers, int papersWithResults, int graded, int correct, int wrong,
                         int blank, int review) {}

    /** 错因分布：上期与本期次数，附证据题。 */
    public record Cause(String name, int previous, int current, List<Evidence> evidence) {}

    /** 基线：本期正确率、上期正确率、同班均正确率与班级规模，无班级数据时 classRate/classSize 为 null。 */
    public record Baseline(Integer currentRate, Integer previousRate, Integer classRate, Integer classSize,
                           int targetRate, boolean hasClassData) {}

    /** 知识点对比：历史与本期的题量、正确数与掌握状态变化。 */
    public record Point(String id, String name, String subject, String tier, int previousCount, int previousCorrect,
                        int historicalCount, int historicalCorrect, int currentCount, int currentCorrect,
                        String previousStatus, String currentStatus, String change, List<Evidence> evidence) {}

    /** 最近一次试卷：本次与上次的题量、正确数对比与初步改进点。 */
    public record Latest(String id, String title, LocalDateTime time, int graded, int correct, int wrong,
                         int priorGraded, int priorCorrect, List<String> improvement, List<Evidence> evidence) {}

    /** 分层统计：某难度或复杂度层的题量与对错分布，level 为 0 表示未标注。 */
    public record ComplexityResult(int level, int graded, int correct, int blank, int review) {}

    /** 分科统计：某学科的题量与对错分布。 */
    public record SubjectResult(String subject, int graded, int correct, int blank, int review) {}

    /** 分科周趋势。 */
    public record SubjectTrend(String subject, int graded, int correct, int blank) {}

    /** 单周趋势：整体与分科的题量、正确数。 */
    public record WeekTrend(LocalDate from, LocalDate to, int graded, int correct, int blank,
                            List<SubjectTrend> subjects) {}

    /** 作答观察：某个时间点的结论，repeated 表示该题此前已出现过。 */
    public record Observation(LocalDateTime time, String outcome, boolean repeated, Evidence question) {}

    /** 掌握状态变更：变更时间、新状态、距首次答错天数与证据。 */
    public record Change(LocalDateTime time, String status, Long daysSinceFirstWrong, List<Evidence> evidence) {}

    /** 结论发现：一句结论 + 一句核对建议 + 证据。 */
    public record Finding(String message, String verification, List<Evidence> evidence) {}

    /** 单周证据：近 6 周每周的正确/错误/空白/未判定与去重题数。 */
    public record WeekEvidence(LocalDate week, int correct, int wrong, int blank, int uncertain, int distinctQuestions) {}

    /** 知识点历史：周度证据、观察流水、状态变更与结论发现。 */
    public record PointHistory(String id, String name, String status, List<WeekEvidence> weeks,
                               List<Observation> observations, List<Change> changes, List<Finding> findings) {}

    /** 试卷逐题观察。 */
    public record PaperMap(String practiceId, String title, List<Observation> questions, String notice) {}

    /** 复习证据：某知识点的一次复习尝试。 */
    public record ReviewEvidence(String pointId, LocalDateTime time, boolean correct, boolean variant, Evidence question) {}

    /** 复习活动计数：总复习次数与变式练习次数。 */
    public record ReviewActivity(long attempts, long variantAttempts) {}

    /** 知识点时间点观察：比 {@link Observation} 多出小题、依据与复杂度。 */
    public record PointObservation(LocalDateTime time, String outcome, String subquestion,
                                   String basis, Integer complexity, Evidence question) {}

    /** 知识点趋势：观察流水与复杂度分层结果。 */
    public record PointTrend(String id, String name, List<PointObservation> observations,
                             List<ComplexityResult> complexityResults) {}

    /** 错因计数。 */
    public record CauseCount(String name, int count) {}

    /** 薄弱知识点：掌握状态、趋势、最近一周表现与错因分布。 */
    public record MasteryPoint(String id, String name, String subject, String status, String flag, String trend,
                               int rate, int sampleCount, int recentCount, int recentCorrect,
                               LocalDateTime lastWrongAt, String lastCause,
                               List<CauseCount> causes, List<Evidence> evidence) {}

    /** 学情报告返回体：前端与家长回执共用，字段只增不改，避免破坏既有展示。 */
    public record Report(LocalDate week, LocalDate latestAnswerDate, List<String> subjects, List<SubjectResult> subjectResults,
                         List<ComplexityResult> complexityResults,
                         List<ComplexityResult> difficultyResults,
                         Period current, Period previous, Baseline baseline,
                         List<Cause> causes, List<Point> points, List<MasteryPoint> masteryPoints, Latest latest,
                         List<PointHistory> histories, List<PaperMap> paperMaps,
                         ReviewActivity reviewActivity, List<ReviewEvidence> reviewEvidence, List<PointTrend> pointTrends,
                         List<WeekTrend> weeklyTrend,
                         /* 英语学科画像：仅全科报告或英语科目报告返回，其它科目为 null 且不输出该字段。 */
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         EnglishProfile englishProfile,
                         /* 全学科分层画像：白名单内的科目都返回，不在白名单的科目为 null 且不输出该字段。 */
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         LevelProfile levelProfile) {}

    /** 归一化后的作答行：统计层的一切计算都基于它，构造后不可变。 */
    record Answer(Evidence evidence, String subject, LocalDateTime time, Boolean correct, String status,
                  Integer errorType, Integer difficulty, Integer complexity, String sourcePractice, String sourceQuestion,
                  List<KnowledgeAssessment> points, List<GradingFields.PointEvidence> pointEvidence) {

        /** 题目身份：题干过短时退回题目 ID，否则用去空白后的题干，避免同一题干被算作多题。 */
        String identity() {
            // Compare exact printed material after whitespace normalization. Preserve operators and case.
            String printed = evidence.original() == null ? "" : evidence.original().replaceAll("\\s+", "");
            return printed.length() < 24 ? "id:" + evidence.questionId() : "content:" + printed;
        }

        String outcome() { return blank() ? "blank" : assessed() ? (correct ? "correct" : "wrong") : "uncertain"; }

        Observation observation(boolean repeated) { return new Observation(time, outcome(), repeated, evidence); }

        boolean blank() { return "blank".equals(status); }

        boolean assessed() { return correct != null && !blank() && !"ungraded".equals(status); }

        boolean wrong() { return assessed() && !correct; }

        /** 答错、空白或未判定，都是需要关注的表现。 */
        boolean issue() { return wrong() || blank() || "ungraded".equals(status); }

        String cause() { return errorType == null ? UNCLASSIFIED : CAUSES.getOrDefault(errorType, UNCLASSIFIED); }

        /** 错因优先取批改时写在 error_reason 开头的固定标签；旧数据先按 error_type 归类，再按原因文本兜底。 */
        String causeTag() {
            String tag = reasonTag(evidence.errorReason());
            if (!tag.isEmpty()) return tag;
            String normalized = normalizedCause(cause());
            if (!normalized.isEmpty()) return normalized;
            String fromReason = normalizedCause(evidence.errorReason());
            if (!fromReason.isEmpty()) return fromReason;
            return cause();
        }
    }

    /** 知识点聚合键：学科 + 知识点名称。 */
    record PointKey(String subject, String name) {}

    /** 试卷精简视图：ID、标题与作答时间。 */
    record Paper(String id, String title, LocalDateTime time) {}

    /** 周报（默认周期）。 */
    public Report report(Long tenant, Long student, LocalDate requested, String subject) {
        return report(tenant, student, requested, subject, "week");
    }

    /**
     * 生成学情报告。
     *
     * @param tenant    租户 ID，可为 null
     * @param student   学生 ID
     * @param requested 统计基准日，null 表示今天；不得晚于今天
     * @param subject   学科编码，null 或空白表示全科
     * @param period    week / month / quarter
     * @return 报告；学生无任何练习时各列表为空、baseline 为 null 值结构
     */
    public Report report(Long tenant, Long student, LocalDate requested, String subject, String period) {
        Span span = span(period, requested);
        LocalDate start = span.from();
        LocalDate end = span.to();
        LocalDate previous = switch (period) {
            case "month" -> start.minusMonths(1);
            case "quarter" -> start.minusMonths(3);
            default -> start.minusWeeks(1);
        };
        LocalDate previousLast = start.minusDays(1);
        LocalDate comparableEnd = previous.plusDays(java.time.temporal.ChronoUnit.DAYS.between(start, end));
        // 上期截止日：本期已完整走完时用上期自然末日，否则按等长天数对齐，保证两期可比。
        LocalDate previousEnd = end.equals(span.last()) || comparableEnd.isAfter(previousLast) ? previousLast : comparableEnd;
        LocalDate week = end.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        String selected = subject == null || subject.isBlank() ? null : subject.strip();
        var subjects = queries.subjects(tenant, student);
        var answers = queries.answers(tenant, student, end, selected);
        var papers = queries.papers(tenant, student, previous, end, selected);
        var currentAnswers = metrics.inPeriod(answers, start, end);
        var previousAnswers = metrics.inPeriod(answers, previous, previousEnd);
        var historical = answers.stream().filter(a -> a.time().toLocalDate().isBefore(start)).toList();
        var currentResultIds = currentAnswers.stream().map(a -> a.evidence().practiceId())
                .collect(java.util.stream.Collectors.toSet());
        var latestPaper = papers.stream().filter(p -> currentResultIds.contains(p.id())).findFirst().orElse(null);
        var currentPeriod = metrics.summarize(start, end, papers, currentAnswers);
        var previousPeriod = metrics.summarize(previous, previousEnd, papers, previousAnswers);
        var bySubject = currentAnswers.stream().filter(a -> a.subject() != null)
                .collect(java.util.stream.Collectors.groupingBy(Answer::subject));
        var subjectResults = subjects.stream().filter(code -> selected == null || selected.equals(code)).map(code -> {
            var rows = bySubject.getOrDefault(code, List.of());
            int assessed = metrics.graded(rows);
            int blank = (int) rows.stream().filter(Answer::blank).count();
            return new SubjectResult(code, assessed, metrics.correct(rows), blank, rows.size() - assessed - blank);
        }).toList();
        LocalDate latestAnswerDate = answers.isEmpty() ? null : answers.get(0).time().toLocalDate();
        // 英语画像独立取数，只在全科报告或英语科目报告时计算，其它科目直接为 null；周期与 current 同源。
        var englishProfile = EnglishProfileService.covers(selected)
                ? english.profile(tenant, student, start, end) : null;
        // 分层画像同为独立取数，学科白名单内的科目都输出，不在白名单的科目为 null，不影响其它字段。
        var levelProfile = levels.covers(selected)
                ? levels.profile(tenant, student, selected, start, end) : null;
        return new Report(start, latestAnswerDate, subjects, subjectResults, metrics.complexityResults(currentAnswers),
                metrics.difficultyResults(currentAnswers), currentPeriod, previousPeriod,
                metrics.baseline(currentPeriod, previousPeriod,
                        queries.classTotals(tenant, student, start, end, selected)),
                metrics.causes(previousAnswers, currentAnswers),
                metrics.points(currentAnswers, previousAnswers, historical), knowledge.masteryPoints(answers, end),
                metrics.latest(latestPaper, answers),
                selected == null ? List.of() : knowledge.histories(answers, week),
                selected == null ? List.of() : metrics.paperMaps(currentAnswers),
                queries.reviewActivity(tenant, student, start, end, selected),
                queries.reviewEvidence(tenant, student, week.minusWeeks(5), end, selected),
                metrics.pointTrends(answers, start),
                metrics.weeklyTrend(answers, week), englishProfile, levelProfile);
    }

    /** 提取 error_reason 开头的固定错因标签，非白名单标签一律丢弃，防止自由文本污染统计。 */
    static String reasonTag(String reason) {
        if (reason == null) return "";
        var matcher = REASON_TAG.matcher(reason.strip());
        if (!matcher.find()) return "";
        String tag = matcher.group(1);
        return REASON_TAGS.contains(tag) ? tag : "";
    }

    /** 把旧数据的中文错因自由文本归一为固定标签，无法归类时返回空串。 */
    static String normalizedCause(String cause) {
        if (cause == null) return "";
        if (cause.contains("概念") || cause.contains("知识")) return "概念不清";
        if (cause.contains("计算")) return "计算错误";
        if (cause.contains("审题")) return "审题错误";
        if (cause.contains("步骤") || cause.contains("策略")) return "步骤缺失";
        if (cause.contains("未作答") || cause.contains("空白")) return "未作答";
        return "";
    }
}
