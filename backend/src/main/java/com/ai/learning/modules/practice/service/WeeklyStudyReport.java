package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.english.dto.EnglishProfile;
import com.ai.learning.modules.english.service.EnglishProfileService;
import com.ai.learning.modules.practice.dto.LevelProfile;
import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class WeeklyStudyReport {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Map<Integer, String> CAUSES = Map.of(
            1, "知识点缺失", 2, "计算失误", 3, "审题不清", 4, "概念混淆", 5, "解题策略不当", 6, "其他");
    private static final String UNCLASSIFIED = "未归类";
    /** 错因固定标签，批改时写在 error_reason 开头。 */
    private static final List<String> REASON_TAGS = List.of("计算错误", "概念不清", "步骤缺失", "审题错误", "未作答");
    private static final Pattern REASON_TAG = Pattern.compile("^【([^】]{2,6})】");
    /** 阶段目标正确率，暂不开放配置。 */
    private static final int TARGET_RATE = 80;
    /** 班均最少参与人数，低于该值视为样本不足，不计算班均。 */
    private static final int MIN_CLASS_STUDENTS = 3;

    private final JdbcTemplate db;
    private final GradingFields fields;
    private final MasterySettings mastery;
    private final EnglishProfileService english;
    private final SubjectLevelProfileService levels;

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

    public record Evidence(String practiceId, String questionId, String questionNo, String title,
                           @com.fasterxml.jackson.annotation.JsonIgnore String original,
                           @com.fasterxml.jackson.annotation.JsonIgnore String errorReason) {}
    public record Period(LocalDate from, LocalDate to, int papers, int papersWithResults, int graded, int correct, int wrong,
                         int blank, int review) {}
    public record Cause(String name, int previous, int current, List<Evidence> evidence) {}
    public record Baseline(Integer currentRate, Integer previousRate, Integer classRate, Integer classSize,
                           int targetRate, boolean hasClassData) {}
    public record Point(String id, String name, String subject, String tier, int previousCount, int previousCorrect,
                        int historicalCount, int historicalCorrect, int currentCount, int currentCorrect,
                        String previousStatus, String currentStatus, String change, List<Evidence> evidence) {}
    public record Latest(String id, String title, LocalDateTime time, int graded, int correct, int wrong,
                         int priorGraded, int priorCorrect, List<String> improvement, List<Evidence> evidence) {}
    public record ComplexityResult(int level, int graded, int correct, int blank, int review) {}
    public record SubjectResult(String subject, int graded, int correct, int blank, int review) {}
    public record SubjectTrend(String subject, int graded, int correct, int blank) {}
    public record WeekTrend(LocalDate from, LocalDate to, int graded, int correct, int blank,
                            List<SubjectTrend> subjects) {}
    public record Observation(LocalDateTime time, String outcome, boolean repeated, Evidence question) {}
    public record Change(LocalDateTime time, String status, Long daysSinceFirstWrong, List<Evidence> evidence) {}
    public record Finding(String message, String verification, List<Evidence> evidence) {}
    public record WeekEvidence(LocalDate week, int correct, int wrong, int blank, int uncertain, int distinctQuestions) {}
    public record PointHistory(String id, String name, String status, List<WeekEvidence> weeks,
                               List<Observation> observations, List<Change> changes, List<Finding> findings) {}
    public record PaperMap(String practiceId, String title, List<Observation> questions, String notice) {}
    public record ReviewEvidence(String pointId, LocalDateTime time, boolean correct, boolean variant, Evidence question) {}
    public record ReviewActivity(long attempts, long variantAttempts) {}
    public record PointObservation(LocalDateTime time, String outcome, String subquestion,
                                   String basis, Integer complexity, Evidence question) {}
    public record PointTrend(String id, String name, List<PointObservation> observations,
                             List<ComplexityResult> complexityResults) {}
    public record CauseCount(String name, int count) {}
    public record MasteryPoint(String id, String name, String subject, String status, String flag, String trend,
                               int rate, int sampleCount, int recentCount, int recentCorrect,
                               LocalDateTime lastWrongAt, String lastCause,
                               List<CauseCount> causes, List<Evidence> evidence) {}
    public record Report(LocalDate week, LocalDate latestAnswerDate, List<String> subjects, List<SubjectResult> subjectResults, List<ComplexityResult> complexityResults,
                         List<ComplexityResult> difficultyResults,
                         Period current, Period previous, Baseline baseline,
                         List<Cause> causes, List<Point> points, List<MasteryPoint> masteryPoints, Latest latest, List<PointHistory> histories, List<PaperMap> paperMaps,
                         ReviewActivity reviewActivity, List<ReviewEvidence> reviewEvidence, List<PointTrend> pointTrends,
                         List<WeekTrend> weeklyTrend,
                         /* 英语学科画像：仅全科报告或英语科目报告返回，其它科目为 null 且不输出该字段。 */
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         EnglishProfile englishProfile,
                         /* 全学科分层画像：白名单内的科目都返回，不在白名单的科目为 null 且不输出该字段。 */
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         LevelProfile levelProfile) {}

    private record Answer(Evidence evidence, String subject, LocalDateTime time, Boolean correct, String status,
                          Integer errorType, Integer difficulty, Integer complexity, String sourcePractice, String sourceQuestion,
                          List<KnowledgeAssessment> points, List<GradingFields.PointEvidence> pointEvidence) {
        String identity() {
            // Compare exact printed material after whitespace normalization. Preserve operators and case.
            String printed = evidence.original == null ? "" : evidence.original.replaceAll("\\s+", "");
            return printed.length() < 24 ? "id:" + evidence.questionId : "content:" + printed;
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
            String tag = reasonTag(evidence.errorReason);
            if (!tag.isEmpty()) return tag;
            String normalized = normalizedCause(cause());
            if (!normalized.isEmpty()) return normalized;
            String fromReason = normalizedCause(evidence.errorReason);
            if (!fromReason.isEmpty()) return fromReason;
            return cause();
        }
    }
    private record PointKey(String subject, String name) {}
    private record Paper(String id, String title, LocalDateTime time) {}

    public Report report(Long tenant, Long student, LocalDate requested, String subject) {
        return report(tenant, student, requested, subject, "week");
    }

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
        LocalDate previousEnd = end.equals(span.last()) || comparableEnd.isAfter(previousLast) ? previousLast : comparableEnd;
        LocalDate week = end.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        // 趋势图需要覆盖最近 8 周，查询下界取上期与趋势起点中更早的一个。
        LocalDate trendStart = week.minusWeeks(7);
        String selected = subject == null || subject.isBlank() ? null : subject.strip();
        var subjects = db.queryForList("SELECT DISTINCT p.subject FROM t_practice p WHERE " + LearningHistory.SCOPE
                + " AND p.subject IS NOT NULL ORDER BY p.subject", String.class, tenant, student.toString(), student);
        var answerRows = db.query("""
                SELECT p.id AS pid, p.title, p.subject, COALESCE(p.exam_time, p.finish_time) AS study_time, q.id AS qid, q.question_no,
                       q.difficulty, q.cognitive_complexity, q.content, a.error_reason, sw.source_practice_id, sw.source_question_id,
                       kp.name AS point_name, a.is_correct, a.grade_status, a.error_type, a.knowledge_points, a.student_answer
                """ + LearningHistory.ANSWERS.replace(" WHERE ", """
                  LEFT JOIN t_similar_written_review sw ON sw.graded_practice_id = p.id
                  LEFT JOIN t_knowledge_point kp ON kp.id = q.knowledge_point_id AND kp.deleted = 0
                  WHERE
                """) + LearningHistory.SCOPE + """
                  AND COALESCE(p.exam_time, p.finish_time) < ? AND (? IS NULL OR p.subject = ?)
                  ORDER BY COALESCE(p.exam_time, p.finish_time) DESC, p.id DESC, q.question_no, q.id, a.update_time DESC, a.id DESC
                """, (rs, row) -> {
            var knowledge = fields.points(rs.getString("knowledge_points"));
            String fallback = rs.getString("point_name");
            if (knowledge.isEmpty() && fallback != null && !fallback.isBlank()) {
                knowledge = List.of(new KnowledgeAssessment(fallback, "", ""));
            }
            String status = rs.getString("grade_status");
            String answer = rs.getString("student_answer");
            String reason = rs.getString("error_reason");
            if ("未识别到完整有效作答".equals(reason)) status = "ungraded";
            // A legacy wrong row with no recorded answer cannot prove a true blank.
            if (status == null || "wrong".equals(status)) {
                if (answer == null || answer.isBlank() || "未作答".equals(answer.strip())) status = "ungraded";
            }
            return new Answer(new Evidence(rs.getString("pid"), rs.getString("qid"), rs.getString("question_no"),
                    rs.getString("title"), rs.getString("content"), rs.getString("error_reason")), rs.getString("subject"), rs.getObject("study_time", LocalDateTime.class),
                    rs.getObject("is_correct", Boolean.class), status,
                    rs.getObject("error_type", Integer.class), rs.getObject("difficulty", Integer.class), rs.getObject("cognitive_complexity", Integer.class),
                    rs.getString("source_practice_id"), rs.getString("source_question_id"), knowledge, fields.pointEvidence(rs.getString("knowledge_points")));
        }, tenant, student.toString(), student, end.plusDays(1).atStartOfDay(), selected, selected);
        var currentVersions = new LinkedHashMap<List<String>, Answer>();
        for (var answer : answerRows) {
            currentVersions.putIfAbsent(List.of(answer.evidence.practiceId, answer.evidence.questionId), answer);
        }
        var answers = List.copyOf(currentVersions.values());
        var papers = db.query("SELECT p.id, p.title, COALESCE(p.exam_time, p.finish_time) AS study_time FROM t_practice p WHERE " + LearningHistory.SCOPE + """
                AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ? AND (? IS NULL OR p.subject = ?)
                ORDER BY COALESCE(p.exam_time, p.finish_time) DESC, p.id DESC
                """, (rs, row) -> new Paper(rs.getString("id"), rs.getString("title"),
                rs.getObject("study_time", LocalDateTime.class)), tenant, student.toString(), student,
                previous.atStartOfDay(), end.plusDays(1).atStartOfDay(), selected, selected);
        var currentAnswers = inPeriod(answers, start, end);
        var previousAnswers = inPeriod(answers, previous, previousEnd);
        var historical = answers.stream().filter(a -> a.time.toLocalDate().isBefore(start)).toList();
        var currentResultIds = currentAnswers.stream().map(a -> a.evidence.practiceId).collect(java.util.stream.Collectors.toSet());
        var latestPaper = papers.stream().filter(p -> currentResultIds.contains(p.id)).findFirst().orElse(null);
        var currentPeriod = summarize(start, end, papers, currentAnswers);
        var previousPeriod = summarize(previous, previousEnd, papers, previousAnswers);
        var bySubject = currentAnswers.stream().filter(a -> a.subject != null)
                .collect(java.util.stream.Collectors.groupingBy(Answer::subject));
        var subjectResults = subjects.stream().filter(code -> selected == null || selected.equals(code)).map(code -> {
            var rows = bySubject.getOrDefault(code, List.of());
            int assessed = graded(rows);
            int blank = (int) rows.stream().filter(Answer::blank).count();
            return new SubjectResult(code, assessed, correct(rows), blank, rows.size() - assessed - blank);
        }).toList();
        LocalDate latestAnswerDate = answers.isEmpty() ? null : answers.get(0).time().toLocalDate();
        // 英语画像独立取数，只在全科报告或英语科目报告时计算，其它科目直接为 null；周期与 current 同源。
        var englishProfile = EnglishProfileService.covers(selected)
                ? english.profile(tenant, student, start, end) : null;
        // 分层画像同为独立取数，学科白名单内的科目都输出，不在白名单的科目为 null，不影响其它字段。
        var levelProfile = levels.covers(selected)
                ? levels.profile(tenant, student, selected, start, end) : null;
        return new Report(start, latestAnswerDate, subjects, subjectResults, complexityResults(currentAnswers),
                difficultyResults(currentAnswers), currentPeriod, previousPeriod,
                baseline(tenant, student, start, end, currentPeriod, previousPeriod, selected),
                causes(previousAnswers, currentAnswers),
                points(currentAnswers, previousAnswers, historical), masteryPoints(answers, end), latest(latestPaper, answers),
                selected == null ? List.of() : histories(answers, week),
                selected == null ? List.of() : paperMaps(currentAnswers),
                reviewActivity(tenant, student, start, end, selected),
                reviewEvidence(tenant, student, week.minusWeeks(5), end, selected), pointTrends(answers, start),
                weeklyTrend(answers, week), englishProfile, levelProfile);
    }

    private List<PointTrend> pointTrends(List<Answer> answers, LocalDate start) {
        var observations = new LinkedHashMap<String, Map<List<String>, PointObservation>>();
        var names = new LinkedHashMap<String, String>();
        for (Answer answer : answers) {
            for (var point : answer.pointEvidence) {
                if (point.knowledgeId().isBlank()) continue;
                names.putIfAbsent(point.knowledgeId(), point.name());
                String outcome = answer.blank() ? "blank" : answer.assessed() ? point.outcome() : "uncertain";
                var key = List.of(answer.evidence.practiceId, answer.evidence.questionId, point.subquestion());
                var items = observations.computeIfAbsent(point.knowledgeId(), ignored -> new LinkedHashMap<>());
                var observation = new PointObservation(answer.time, outcome, point.subquestion(), point.basis(),
                        point.complexity(), answer.evidence);
                items.merge(key, observation, (first, second) -> first.outcome().equals(second.outcome()) ? first
                        : new PointObservation(answer.time, "uncertain", point.subquestion(), "", null, answer.evidence));
            }
        }
        return observations.entrySet().stream().map(entry -> {
            var rows = List.copyOf(entry.getValue().values());
            var distribution = List.of(1, 2, 3).stream().map(level -> {
                var group = rows.stream().filter(row -> level.equals(row.complexity())
                        && !row.time().toLocalDate().isBefore(start)).toList();
                int correct = (int) group.stream().filter(row -> "correct".equals(row.outcome())).count();
                int wrong = (int) group.stream().filter(row -> "wrong".equals(row.outcome())).count();
                int blank = (int) group.stream().filter(row -> "blank".equals(row.outcome())).count();
                return new ComplexityResult(level, correct + wrong, correct, blank, group.size() - correct - wrong - blank);
            }).toList();
            return new PointTrend(entry.getKey(), names.get(entry.getKey()), rows, distribution);
        }).toList();
    }

    private List<ComplexityResult> complexityResults(List<Answer> answers) {
        return distribution(answers, Answer::complexity);
    }

    /** 按题目难度（1 简单 / 2 中等 / 3 困难）分组统计对错；未标注难度单列为 0。 */
    private List<ComplexityResult> difficultyResults(List<Answer> answers) {
        return distribution(answers, Answer::difficulty);
    }

    private List<ComplexityResult> distribution(List<Answer> answers,
                                                 java.util.function.Function<Answer, Integer> levelOf) {
        var byLevel = answers.stream().collect(java.util.stream.Collectors.groupingBy(answer -> {
            Integer level = levelOf.apply(answer);
            return level != null && level >= 1 && level <= 3 ? level : 0;
        }));
        return List.of(1, 2, 3, 0).stream().map(level -> {
            var rows = byLevel.getOrDefault(level, List.of());
            int assessed = graded(rows);
            int blank = (int) rows.stream().filter(Answer::blank).count();
            return new ComplexityResult(level, assessed, correct(rows), blank, rows.size() - assessed - blank);
        }).toList();
    }

    /**
     * 近期薄弱知识点：近 30 天出现答错、空白或未判定记录的知识点全量列出。
     * 掌握状态取近 180 天作答的衰减加权正确率，再结合最近一次作答与错因修正。
     */
    private List<MasteryPoint> masteryPoints(List<Answer> answers, LocalDate reference) {
        LocalDate windowStart = reference.minusDays(Math.max(1, mastery.windowDays) - 1L);
        LocalDate recentStart = reference.minusDays(29);
        var samples = new LinkedHashMap<PointKey, List<Answer>>();
        var problems = new LinkedHashMap<PointKey, List<Answer>>();
        for (var answer : answers) {
            LocalDate day = answer.time.toLocalDate();
            if (day.isAfter(reference) || day.isBefore(windowStart)) continue;
            for (String name : answer.points.stream().map(KnowledgeAssessment::name).distinct().toList()) {
                var key = new PointKey(answer.subject, name);
                if (answer.assessed()) samples.computeIfAbsent(key, ignored -> new ArrayList<>()).add(answer);
                if (!day.isBefore(recentStart) && answer.issue()) {
                    problems.computeIfAbsent(key, ignored -> new ArrayList<>()).add(answer);
                }
            }
        }
        return problems.entrySet().stream().map(entry -> {
            var rows = samples.getOrDefault(entry.getKey(), List.of());
            var issues = entry.getValue();
            double rate = weightedRate(rows, reference);
            String status;
            String flag = "";
            Answer latest = rows.isEmpty() ? null : rows.get(0);
            if (rows.size() < Math.max(1, mastery.minSamples)) {
                status = "待评估";
            } else if (rate < mastery.weakRate) {
                status = "未掌握";
            } else if (rate < mastery.masteredRate) {
                status = "待巩固";
            } else if (latest != null && latest.correct) {
                status = "已掌握";
            } else {
                long days = latest == null ? 0 : ChronoUnit.DAYS.between(latest.time.toLocalDate(), reference);
                if (days < mastery.carelessDays) {
                    status = "已掌握";
                    flag = "粗心";
                } else {
                    status = days < mastery.forgetDays ? "待巩固" : "遗忘";
                }
            }
            String lastCause = issueCause(issues.get(0));
            if ("概念不清".equals(lastCause) && !"待评估".equals(status) && !"未掌握".equals(status)) {
                status = "已掌握".equals(status) ? "待巩固" : "未掌握";
                flag = "";
            }
            var recent = rows.stream().limit(10).toList();
            var causes = new LinkedHashMap<String, Integer>();
            for (var issue : issues) causes.merge(issueCause(issue), 1, Integer::sum);
            return new MasteryPoint(entry.getKey().subject + "\u001f" + entry.getKey().name, entry.getKey().name,
                    entry.getKey().subject, status, flag, masteryTrend(rows, reference), (int) Math.round(rate * 100),
                    rows.size(), recent.size(), (int) recent.stream().filter(row -> row.correct).count(),
                    issues.get(0).time, lastCause,
                    causes.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                                    .thenComparing(Map.Entry.comparingByKey()))
                            .map(item -> new CauseCount(item.getKey(), item.getValue())).toList(),
                    evidence(issues, 10));
        }).sorted(Comparator.comparingInt((MasteryPoint point) -> masteryRank(point.status(), point.flag()))
                .thenComparing(MasteryPoint::lastWrongAt, Comparator.reverseOrder())
                .thenComparing(MasteryPoint::name)).toList();
    }

    private String issueCause(Answer answer) {
        if (answer.assessed()) return answer.causeTag();
        String tag = reasonTag(answer.evidence.errorReason);
        if (!tag.isEmpty()) return tag;
        return answer.blank() ? "未作答" : "未判定";
    }

    private String masteryTrend(List<Answer> rows, LocalDate reference) {
        LocalDate currentStart = reference.minusDays(29);
        LocalDate previousStart = reference.minusDays(59);
        var current = rows.stream().filter(row -> !row.time.toLocalDate().isBefore(currentStart)).toList();
        var previous = rows.stream().filter(row -> {
            LocalDate day = row.time.toLocalDate();
            return !day.isBefore(previousStart) && day.isBefore(currentStart);
        }).toList();
        if (current.isEmpty() || previous.isEmpty()) return "→";
        double change = weightedRate(current, reference) - weightedRate(previous, reference);
        return change >= 0.05 ? "↑" : change <= -0.05 ? "↓" : "→";
    }

    /** w = exp(-Δ天 / decayDays)，近期作答权重更高。 */
    private double weightedRate(List<Answer> rows, LocalDate reference) {
        double total = 0;
        double correct = 0;
        for (var row : rows) {
            long days = Math.max(0, ChronoUnit.DAYS.between(row.time.toLocalDate(), reference));
            double weight = Math.exp(-days / (double) Math.max(1, mastery.decayDays));
            total += weight;
            if (row.correct) correct += weight;
        }
        return total == 0 ? 0 : correct / total;
    }

    private int masteryRank(String status, String flag) {
        return switch (status) {
            case "未掌握" -> 0;
            case "遗忘" -> 1;
            case "待巩固" -> 2;
            case "已掌握" -> "粗心".equals(flag) ? 3 : 4;
            default -> 5;
        };
    }

    private static String reasonTag(String reason) {
        if (reason == null) return "";
        var matcher = REASON_TAG.matcher(reason.strip());
        if (!matcher.find()) return "";
        String tag = matcher.group(1);
        return REASON_TAGS.contains(tag) ? tag : "";
    }

    private static String normalizedCause(String cause) {
        if (cause == null) return "";
        if (cause.contains("概念") || cause.contains("知识")) return "概念不清";
        if (cause.contains("计算")) return "计算错误";
        if (cause.contains("审题")) return "审题错误";
        if (cause.contains("步骤") || cause.contains("策略")) return "步骤缺失";
        if (cause.contains("未作答") || cause.contains("空白")) return "未作答";
        return "";
    }

    private ReviewActivity reviewActivity(Long tenant, Long student, LocalDate week, LocalDate end, String subject) {
        return db.queryForObject("""
                SELECT COUNT(*), COUNT(r.variant) FROM t_study_review_attempt r
                JOIN t_practice p ON p.id=r.practice_id AND p.tenant_id <=> r.tenant_id AND p.deleted=0
                WHERE r.tenant_id <=> ? AND r.student_id=? AND r.review_day BETWEEN ? AND ?
                    AND (? IS NULL OR p.subject=?)
                """, (rs, row) -> new ReviewActivity(rs.getLong(1), rs.getLong(2)), tenant, student, week, end, subject, subject);
    }

    private List<ReviewEvidence> reviewEvidence(Long tenant, Long student, LocalDate from, LocalDate to, String subject) {
        return db.query("""
                SELECT r.reviewed_at, r.correct, r.variant IS NOT NULL AS variant_attempt,
                       JSON_UNQUOTE(JSON_EXTRACT(r.topic, '$[1]')) AS point_name,
                       p.subject, p.title, p.id AS pid, q.id AS qid, q.question_no
                FROM t_study_review_attempt r
                JOIN t_practice p ON p.id=r.practice_id AND p.tenant_id <=> r.tenant_id AND p.deleted=0
                JOIN t_question q ON q.id=r.question_id AND q.exam_activity_id=p.id AND q.deleted=0
                WHERE r.tenant_id <=> ? AND r.student_id=? AND r.review_day BETWEEN ? AND ?
                    AND (? IS NULL OR p.subject=?)
                ORDER BY r.reviewed_at, r.id
                """, (rs, row) -> new ReviewEvidence(rs.getString("subject") + "\u001f" + rs.getString("point_name"),
                rs.getObject("reviewed_at", LocalDateTime.class), rs.getBoolean("correct"), rs.getBoolean("variant_attempt"),
                new Evidence(rs.getString("pid"), rs.getString("qid"), rs.getString("question_no"), rs.getString("title"), null, null)),
                tenant, student, from, to, subject, subject);
    }

    private List<PaperMap> paperMaps(List<Answer> answers) {
        var papers = new LinkedHashMap<String, List<Answer>>();
        for (var answer : answers) {
            papers.computeIfAbsent(answer.evidence.practiceId, ignored -> new ArrayList<>()).add(answer);
        }
        return papers.values().stream().map(rows -> new PaperMap(rows.get(0).evidence.practiceId,
                rows.get(0).evidence.title, rows.stream().map(a -> a.observation(false)).toList(), blankNotice(rows))).toList();
    }

    private String blankNotice(List<Answer> rows) {
        int start = rows.size();
        while (start > 0 && rows.get(start - 1).blank()) start--;
        if (start == 0 || rows.size() - start < 3
                || rows.subList(0, start).stream().noneMatch(Answer::assessed)) return "";
        return "卷尾连续 " + (rows.size() - start) + " 题记录为未作答，可核对作答时间和试卷安排。";
    }

    private List<PointHistory> histories(List<Answer> answers, LocalDate week) {
        var grouped = new LinkedHashMap<PointKey, List<Answer>>();
        var chronological = new ArrayList<>(answers);
        Collections.reverse(chronological);
        for (var answer : chronological) {
            for (String name : answer.points.stream().map(KnowledgeAssessment::name).distinct().toList()) {
                grouped.computeIfAbsent(new PointKey(answer.subject, name), ignored -> new ArrayList<>()).add(answer);
            }
        }
        return grouped.entrySet().stream().map(entry -> history(entry.getKey(), entry.getValue(), week)).toList();
    }

    private PointHistory history(PointKey key, List<Answer> rows, LocalDate week) {
        var seen = new HashSet<String>();
        var independent = new LinkedHashMap<String, Answer>();
        var run = new ArrayList<Answer>();
        var changes = new ArrayList<Change>();
        var observations = new ArrayList<Observation>();
        Answer firstWrong = null;
        Boolean previousCorrect = null;
        String status = "证据不足";
        for (var row : rows) {
            String identity = row.identity();
            observations.add(row.observation(!seen.add(identity)));
            if (!row.assessed() || independent.putIfAbsent(identity, row) != null) continue;
            if (row.wrong() && firstWrong == null) firstWrong = row;
            if (!Objects.equals(previousCorrect, row.correct)) run.clear();
            previousCorrect = row.correct;
            run.add(row);
            if (run.size() < 2) continue;
            String next = row.correct ? "基本掌握" :
                    ("基本掌握".equals(status) || "掌握有波动".equals(status) ? "掌握有波动" : "待巩固");
            if (!next.equals(status)) {
                status = next;
                Long days = row.correct && firstWrong != null
                        ? ChronoUnit.DAYS.between(firstWrong.time.toLocalDate(), row.time.toLocalDate()) : null;
                var proof = new ArrayList<>(evidence(run.subList(run.size() - 2, run.size()), 2));
                if (days != null) proof.add(0, firstWrong.evidence);
                changes.add(new Change(row.time, status, days, proof));
            }
        }
        var weeks = new ArrayList<WeekEvidence>();
        for (int offset = 5; offset >= 0; offset--) {
            LocalDate start = week.minusWeeks(offset);
            var window = inPeriod(rows, start, start.plusDays(6));
            weeks.add(new WeekEvidence(start, correct(window), graded(window) - correct(window),
                    (int) window.stream().filter(Answer::blank).count(),
                    (int) window.stream().filter(a -> !a.blank() && !a.assessed()).count(),
                    (int) window.stream().filter(a -> a.assessed() || a.blank()).map(Answer::identity).distinct().count()));
        }
        var findings = findings(independent.values().stream().toList(), rows, status, changes);
        return new PointHistory(key.subject + "\u001f" + key.name, key.name, status, weeks,
                recent(observations, 40), recent(changes, 20), findings);
    }

    private <T> List<T> recent(List<T> rows, int limit) {
        return List.copyOf(rows.subList(Math.max(0, rows.size() - limit), rows.size()));
    }

    private List<Finding> findings(List<Answer> rows, List<Answer> observations, String status, List<Change> changes) {
        var result = new ArrayList<Finding>();
        var latest = recent(rows, 8);
        if ("掌握有波动".equals(status)) {
            result.add(new Finding("曾达到基本掌握，之后有不同题连续答错。",
                    "先用一道同难度新题复测，再比较基础题和变式表现。", changes.get(changes.size() - 1).evidence));
        }
        var causes = new LinkedHashMap<String, List<Answer>>();
        for (var row : latest) {
            String cause = row.causeTag();
            if (row.wrong() && !UNCLASSIFIED.equals(cause) && !"其他".equals(cause)) {
                causes.computeIfAbsent(cause, ignored -> new ArrayList<>()).add(row);
            }
        }
        causes.forEach((cause, matches) -> {
            if (matches.size() >= 2) result.add(new Finding("不同题反复记录为「" + cause + "」。",
                    "对照对应题目的具体错步，再用一道只考该步骤的新题验证。", evidence(matches, 4)));
        });
        var basic = latest.stream().filter(a -> a.correct && a.difficulty != null && a.difficulty == 1).toList();
        var harder = latest.stream().filter(a -> a.wrong() && a.difficulty != null && a.difficulty > 1).toList();
        if (basic.size() >= 2 && harder.size() >= 2) {
            var proof = new ArrayList<>(evidence(basic, 2));
            proof.addAll(evidence(harder, 2));
            result.add(new Finding("基础难度练习答对，较高难度练习出现错误。",
                    "用同知识点的基础题和变式题各一道，检查条件变化后能否独立完成。", proof));
        }
        var wrongSources = new LinkedHashMap<List<String>, Answer>();
        for (var row : observations) {
            if (row.wrong()) wrongSources.put(List.of(row.evidence.practiceId, row.evidence.questionId), row);
        }
        for (var row : recent(observations, 12)) {
            if (!row.assessed() || row.sourcePractice == null || row.sourceQuestion == null) continue;
            var original = wrongSources.get(List.of(row.sourcePractice, row.sourceQuestion));
            if (original == null || !original.time.isBefore(row.time) || original.identity().equals(row.identity())) continue;
            result.add(new Finding(row.correct ? "关联错题之后，同知识点新题答对。" : "关联错题之后，同知识点新题仍错。",
                    "用另一道无提示的新题确认，留意原题和新题的错步是否相同。",
                    List.of(original.evidence, row.evidence)));
        }
        return result;
    }

    /** 近 8 周趋势：每周整体与分科的题量、正确数，供前端绘制折线图。 */
    private List<WeekTrend> weeklyTrend(List<Answer> answers, LocalDate endWeek) {
        List<WeekTrend> result = new ArrayList<>();
        for (int offset = 7; offset >= 0; offset--) {
            LocalDate from = endWeek.minusWeeks(offset);
            LocalDate to = from.plusWeeks(1).minusDays(1);
            var rows = inPeriod(answers, from, to);
            var bySubject = rows.stream().filter(a -> a.subject != null)
                    .collect(java.util.stream.Collectors.groupingBy(Answer::subject));
            var subjects = bySubject.entrySet().stream()
                    .sorted(java.util.Map.Entry.comparingByKey())
                    .map(entry -> new SubjectTrend(entry.getKey(), graded(entry.getValue()),
                            correct(entry.getValue()),
                            (int) entry.getValue().stream().filter(Answer::blank).count()))
                    .toList();
            result.add(new WeekTrend(from, to, graded(rows), correct(rows),
                    (int) rows.stream().filter(Answer::blank).count(), subjects));
        }
        return result;
    }

    private List<Answer> inPeriod(List<Answer> answers, LocalDate from, LocalDate to) {
        return answers.stream().filter(a -> between(a.time.toLocalDate(), from, to)).toList();
    }

    private boolean between(LocalDate date, LocalDate from, LocalDate to) {
        return !date.isBefore(from) && !date.isAfter(to);
    }

    private Period summarize(LocalDate from, LocalDate to, List<Paper> papers, List<Answer> answers) {
        int count = (int) papers.stream().filter(p -> between(p.time.toLocalDate(), from, to)).count();
        int graded = graded(answers);
        int correct = correct(answers);
        int blank = (int) answers.stream().filter(Answer::blank).count();
        int withResults = (int) answers.stream().map(a -> a.evidence.practiceId).distinct().count();
        return new Period(from, to, count, withResults, graded, correct, graded - correct, blank, answers.size() - graded - blank);
    }

    private int graded(List<Answer> answers) {
        return (int) answers.stream().filter(Answer::assessed).count();
    }

    private int correct(List<Answer> answers) {
        return (int) answers.stream().filter(a -> a.assessed() && a.correct).count();
    }

    /**
     * 基线对比：学生本期正确率挂到自身上期、同班同周期均值和阶段目标上。
     * 班均与本报告同一口径（correct / (graded + blank)），班级或样本不足时不给班均。
     */
    private Baseline baseline(Long tenant, Long student, LocalDate from, LocalDate to,
                              Period current, Period previous, String subject) {
        Integer currentRate = rate(current.correct(), current.graded() + current.blank());
        Integer previousRate = rate(previous.correct(), previous.graded() + previous.blank());
        int[] classTotals = classTotals(tenant, student, from, to, subject);
        if (classTotals == null) {
            return new Baseline(currentRate, previousRate, null, null, TARGET_RATE, false);
        }
        return new Baseline(currentRate, previousRate, rate(classTotals[2], classTotals[1] + classTotals[3]),
                classTotals[0], TARGET_RATE, true);
    }

    private Integer rate(int correct, int total) {
        return total <= 0 ? null : (int) Math.round(correct * 100d / total);
    }

    /** 返回 {参与统计人数, 已批改题数, 正确题数, 未作答题数}；无班级或样本不足返回 null。 */
    private int[] classTotals(Long tenant, Long student, LocalDate from, LocalDate to, String subject) {
        Long classId = db.query("""
                SELECT c.id FROM t_class_user m
                JOIN t_class c ON c.id = m.class_id AND c.tenant_id = m.tenant_id AND c.deleted = 0
                WHERE m.user_id = ? AND m.tenant_id <=> ? AND m.role_type = 'STUDENT' AND m.status = 1
                ORDER BY m.join_time DESC, m.id DESC LIMIT 1
                """, (rs, row) -> rs.getLong(1), student, tenant).stream().findFirst().orElse(null);
        if (classId == null) return null;
        // 一条语句完成整班聚合：成员、期间作答和去重都在上；题级口径与上方答案归一一致。
        int[] totals = db.query("""
                WITH members AS (
                    SELECT DISTINCT m.user_id AS uid FROM t_class_user m
                    WHERE m.class_id = ? AND m.tenant_id <=> ? AND m.role_type = 'STUDENT' AND m.status = 1
                        AND m.user_id IS NOT NULL
                ), answers AS (
                    SELECT m.uid, p.id AS pid, a.question_id, a.is_correct,
                           CASE
                               WHEN COALESCE(a.error_reason,'') = '未识别到完整有效作答' THEN 'ungraded'
                               WHEN (a.grade_status IS NULL OR a.grade_status = 'wrong')
                                   AND TRIM(COALESCE(a.student_answer,'')) IN ('', '未作答') THEN 'ungraded'
                               ELSE a.grade_status
                           END AS status,
                           ROW_NUMBER() OVER (PARTITION BY m.uid, p.id, a.question_id
                               ORDER BY a.update_time DESC, a.id DESC) AS rn
                    FROM members m
                    JOIN t_practice p ON p.tenant_id <=> ?
                        AND (p.student_code = CAST(m.uid AS CHAR) OR (p.user_id = m.uid AND EXISTS (
                            SELECT 1 FROM t_user owner WHERE owner.id = p.user_id AND owner.user_no = p.student_code)))
                        AND COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
                        AND COALESCE(p.exam_time, p.finish_time) >= ? AND COALESCE(p.exam_time, p.finish_time) < ?
                        AND (? IS NULL OR p.subject = ?)
                    JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
                    JOIN t_question q ON q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0
                ), latest AS (
                    SELECT * FROM answers WHERE rn = 1
                ), valid AS (
                    SELECT uid, is_correct,
                           CASE WHEN is_correct IS NOT NULL AND COALESCE(status,'') NOT IN ('blank','ungraded')
                               THEN 1 ELSE 0 END AS graded,
                           CASE WHEN COALESCE(status,'') = 'blank' THEN 1 ELSE 0 END AS blank
                    FROM latest
                )
                SELECT COUNT(DISTINCT CASE WHEN graded = 1 OR blank = 1 THEN uid END),
                       COALESCE(SUM(graded),0),
                       COALESCE(SUM(CASE WHEN graded = 1 AND is_correct = 1 THEN 1 ELSE 0 END),0),
                       COALESCE(SUM(blank),0)
                FROM valid
                """, (rs, row) -> new int[]{rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)},
                classId, tenant, tenant, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), subject, subject)
                .stream().findFirst().orElse(null);
        if (totals == null || totals[0] < MIN_CLASS_STUDENTS || totals[1] + totals[3] == 0) return null;
        return totals;
    }

    private List<Cause> causes(List<Answer> previous, List<Answer> current) {
        // 与批改写回的固定标签保持一致；人工改判和旧数据都会归一到这五个标签。
        var labels = new ArrayList<>(REASON_TAGS);
        labels.add("其他");
        labels.add(UNCLASSIFIED);
        return labels.stream().map(name -> {
            var now = current.stream().filter(a -> a.wrong() && a.causeTag().equals(name)).toList();
            var past = previous.stream().filter(a -> a.wrong() && a.causeTag().equals(name)).toList();
            return new Cause(name, past.size(), now.size(),
                    evidence(java.util.stream.Stream.concat(now.stream(), past.stream()).toList(), 12));
        }).filter(c -> c.current > 0 || c.previous > 0)
                .sorted(Comparator.comparingInt(Cause::current).reversed()
                        .thenComparing(Comparator.comparingInt(Cause::previous).reversed()).thenComparing(Cause::name))
                .toList();
    }

    private List<Point> points(List<Answer> current, List<Answer> previous, List<Answer> historical) {
        var currentMap = byPoint(current);
        var previousMap = byPoint(previous);
        var priorMap = byPoint(historical);
        var keys = new HashSet<>(priorMap.keySet());
        keys.addAll(currentMap.keySet());
        return keys.stream().map(key -> {
            var now = currentMap.getOrDefault(key, List.of());
            var prior = priorMap.getOrDefault(key, List.of()).stream().limit(8).toList();
            var last = previousMap.getOrDefault(key, List.of());
            var oldStatus = mastery(prior);
            var newStatus = now.size() < 2 ? oldStatus : mastery(now);
            String change = now.isEmpty() ? "本周未考到" : now.size() == 1
                    ? (correct(now) == 1 && !prior.isEmpty() && correct(prior) < prior.size() ? "有进步迹象" : "本周样本较少")
                    : prior.size() < 2 ? "新增评估"
                    : masteryRank(newStatus) > masteryRank(oldStatus) ? "掌握有提升"
                    : masteryRank(newStatus) < masteryRank(oldStatus) ? "需回顾" : "表现稳定";
            var all = now.isEmpty() ? prior : now;
            // Difficulty is a practice-level hint until the knowledge catalogue has explicit levels.
            int level = all.stream().filter(Answer::wrong).map(Answer::difficulty).filter(Objects::nonNull)
                    .mapToInt(Integer::intValue).min().orElseGet(() -> all.stream().map(Answer::difficulty)
                            .filter(Objects::nonNull).mapToInt(Integer::intValue).min().orElse(1));
            String tier = level >= 3 ? "拓展" : level == 2 ? "进阶" : "基础";
            var mistakes = java.util.stream.Stream.concat(now.stream(), prior.stream()).filter(Answer::wrong).toList();
            return new Point(key.subject + "\u001f" + key.name, key.name, key.subject, tier, last.size(), correct(last),
                    prior.size(), correct(prior), now.size(), correct(now), oldStatus, newStatus, change,
                    evidence(mistakes, 4));
        }).sorted(Comparator.comparingInt((Point p) -> switch (p.tier) { case "基础" -> 0; case "进阶" -> 1; default -> 2; })
                .thenComparingInt(p -> masteryRank(p.currentStatus))
                .thenComparing(Comparator.comparingInt(Point::currentCount).reversed())
                .thenComparing(Point::name).thenComparing(Point::id)).toList();
    }

    private Map<PointKey, List<Answer>> byPoint(List<Answer> answers) {
        Map<PointKey, List<Answer>> result = new LinkedHashMap<>();
        for (Answer answer : answers) {
            if (!answer.assessed()) continue;
            for (var point : answer.points) {
                result.computeIfAbsent(new PointKey(answer.subject, point.name()), ignored -> new ArrayList<>()).add(answer);
            }
        }
        return result;
    }

    private String mastery(List<Answer> answers) {
        if (answers.size() < 2) return "证据不足";
        int correct = correct(answers);
        if (correct * 100 >= answers.size() * 80) return "基本掌握";
        return correct * 2 >= answers.size() ? "部分掌握" : "待巩固";
    }

    private int masteryRank(String value) {
        return switch (value) { case "基本掌握" -> 3; case "部分掌握" -> 2; case "待巩固" -> 1; default -> 0; };
    }

    private List<Evidence> evidence(List<Answer> answers, int limit) {
        return answers.stream().map(Answer::evidence).distinct().limit(limit).toList();
    }

    private Latest latest(Paper paper, List<Answer> answers) {
        if (paper == null) return null;
        var now = answers.stream().filter(a -> a.evidence.practiceId.equals(paper.id)).toList();
        var subject = now.isEmpty() ? null : now.get(0).subject;
        String previousId = answers.stream().filter(a -> !a.evidence.practiceId.equals(paper.id)
                && Objects.equals(a.subject, subject) && !a.time.isAfter(paper.time) && a.assessed())
                .map(a -> a.evidence.practiceId).findFirst().orElse(null);
        var past = answers.stream().filter(a -> a.evidence.practiceId.equals(previousId)).toList();
        int before = graded(past);
        int current = graded(now);
        var improvements = new ArrayList<>(causes(past, now).stream().filter(c -> before > 0 && current > 0 && !UNCLASSIFIED.equals(c.name)
                && (long) c.current * before < (long) c.previous * current)
                .limit(3).map(c -> c.name + " " + c.previous + "/" + before + " → " + c.current + "/" + current + "（初步）").toList());
        var priorPoints = byPoint(answers.stream().filter(a -> !a.evidence.practiceId.equals(paper.id)
                && !a.time.isAfter(paper.time)).toList());
        for (var entry : byPoint(now).entrySet()) {
            var baseline = priorPoints.getOrDefault(entry.getKey(), List.of()).stream().limit(8).toList();
            var latest = entry.getValue();
            if (!baseline.isEmpty() && correct(baseline) < baseline.size() && correct(latest) == latest.size()) {
                improvements.add(entry.getKey().name + " 此前答对 " + correct(baseline) + "/" + baseline.size()
                        + "，本次 " + latest.size() + "/" + latest.size() + "（初步）");
            }
            if (improvements.size() >= 4) break;
        }
        return new Latest(paper.id, paper.title, paper.time, current, correct(now), current - correct(now),
                before, correct(past), improvements, evidence(now.stream().filter(Answer::wrong).toList(), 4));
    }
}
