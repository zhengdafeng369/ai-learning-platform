package com.ai.learning.modules.practice.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 知识点掌握度分析：薄弱知识点、掌握趋势、知识点历史与结论发现。
 *
 * <p>从 {@link WeeklyStudyMetrics} 再拆一层，原因是有状态推进逻辑（连续两次结论一致才改状态、
 * 概念类错因降级）与「一次算完」的分布统计性质不同，放在一起会让单文件同时承担两类职责。
 * 本类只做纯内存计算，基础计数复用 {@link WeeklyStudyMetrics}，不访问数据库。</p>
 *
 * <p>状态口径：未掌握 &gt; 遗忘 &gt; 待巩固 &gt; 粗心（已掌握）&gt; 已掌握 &gt; 待评估。</p>
 */
class KnowledgeMasteryReport {

    private final MasterySettings mastery;
    private final WeeklyStudyMetrics metrics;

    KnowledgeMasteryReport(MasterySettings mastery, WeeklyStudyMetrics metrics) {
        this.mastery = mastery;
        this.metrics = metrics;
    }

    /**
     * 近期薄弱知识点：近 30 天出现答错、空白或未判定记录的知识点全量列出。
     * 掌握状态取近 180 天作答的衰减加权正确率，再结合最近一次作答与错因修正。
     */
    List<WeeklyStudyReport.MasteryPoint> masteryPoints(List<WeeklyStudyReport.Answer> answers, LocalDate reference) {
        LocalDate windowStart = reference.minusDays(Math.max(1, mastery.windowDays) - 1L);
        LocalDate recentStart = reference.minusDays(29);
        var samples = new LinkedHashMap<WeeklyStudyReport.PointKey, List<WeeklyStudyReport.Answer>>();
        var problems = new LinkedHashMap<WeeklyStudyReport.PointKey, List<WeeklyStudyReport.Answer>>();
        for (var answer : answers) {
            LocalDate day = answer.time().toLocalDate();
            if (day.isAfter(reference) || day.isBefore(windowStart)) continue;
            for (String name : answer.points().stream()
                    .map(com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment::name).distinct().toList()) {
                var key = new WeeklyStudyReport.PointKey(answer.subject(), name);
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
            WeeklyStudyReport.Answer latest = rows.isEmpty() ? null : rows.get(0);
            if (rows.size() < Math.max(1, mastery.minSamples)) {
                status = "待评估";
            } else if (rate < mastery.weakRate) {
                status = "未掌握";
            } else if (rate < mastery.masteredRate) {
                status = "待巩固";
            } else if (latest != null && latest.correct()) {
                status = "已掌握";
            } else {
                long days = latest == null ? 0 : ChronoUnit.DAYS.between(latest.time().toLocalDate(), reference);
                if (days < mastery.carelessDays) {
                    // 近期答错但正确率仍高，判为粗心而非遗忘。
                    status = "已掌握";
                    flag = "粗心";
                } else {
                    status = days < mastery.forgetDays ? "待巩固" : "遗忘";
                }
            }
            String lastCause = issueCause(issues.get(0));
            // 概念类错因优先级高于一次答对：概念不清时不允许判为已掌握。
            if ("概念不清".equals(lastCause) && !"待评估".equals(status) && !"未掌握".equals(status)) {
                status = "已掌握".equals(status) ? "待巩固" : "未掌握";
                flag = "";
            }
            var recent = rows.stream().limit(10).toList();
            var causes = new LinkedHashMap<String, Integer>();
            for (var issue : issues) causes.merge(issueCause(issue), 1, Integer::sum);
            return new WeeklyStudyReport.MasteryPoint(entry.getKey().subject() + "\u001f" + entry.getKey().name(),
                    entry.getKey().name(), entry.getKey().subject(), status, flag, masteryTrend(rows, reference),
                    (int) Math.round(rate * 100), rows.size(), recent.size(),
                    (int) recent.stream().filter(WeeklyStudyReport.Answer::correct).count(),
                    issues.get(0).time(), lastCause,
                    causes.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                                    .thenComparing(Map.Entry.comparingByKey()))
                            .map(item -> new WeeklyStudyReport.CauseCount(item.getKey(), item.getValue())).toList(),
                    metrics.evidence(issues, 10));
        }).sorted(Comparator.comparingInt((WeeklyStudyReport.MasteryPoint point) -> masteryRank(point.status(), point.flag()))
                .thenComparing(WeeklyStudyReport.MasteryPoint::lastWrongAt, Comparator.reverseOrder())
                .thenComparing(WeeklyStudyReport.MasteryPoint::name)).toList();
    }

    /** 单条问题记录的错因：已批改取固定标签，未批改优先读 error_reason 标签，最后按空白/未判定兜底。 */
    private String issueCause(WeeklyStudyReport.Answer answer) {
        if (answer.assessed()) return answer.causeTag();
        String tag = WeeklyStudyReport.reasonTag(answer.evidence().errorReason());
        if (!tag.isEmpty()) return tag;
        return answer.blank() ? "未作答" : "未判定";
    }

    /** 掌握趋势：近 30 天与上一个 30 天的加权正确率差，±5 个百分点以内视为持平。 */
    private String masteryTrend(List<WeeklyStudyReport.Answer> rows, LocalDate reference) {
        LocalDate currentStart = reference.minusDays(29);
        LocalDate previousStart = reference.minusDays(59);
        var current = rows.stream().filter(row -> !row.time().toLocalDate().isBefore(currentStart)).toList();
        var previous = rows.stream().filter(row -> {
            LocalDate day = row.time().toLocalDate();
            return !day.isBefore(previousStart) && day.isBefore(currentStart);
        }).toList();
        if (current.isEmpty() || previous.isEmpty()) return "→";
        double change = weightedRate(current, reference) - weightedRate(previous, reference);
        return change >= 0.05 ? "↑" : change <= -0.05 ? "↓" : "→";
    }

    /** w = exp(-Δ天 / decayDays)，近期作答权重更高。 */
    private double weightedRate(List<WeeklyStudyReport.Answer> rows, LocalDate reference) {
        double total = 0;
        double correct = 0;
        for (var row : rows) {
            long days = Math.max(0, ChronoUnit.DAYS.between(row.time().toLocalDate(), reference));
            double weight = Math.exp(-days / (double) Math.max(1, mastery.decayDays));
            total += weight;
            if (row.correct()) correct += weight;
        }
        return total == 0 ? 0 : correct / total;
    }

    /** 薄弱知识点排序权重：未掌握 &gt; 遗忘 &gt; 待巩固 &gt; 粗心 &gt; 已掌握 &gt; 待评估。 */
    private int masteryRank(String status, String flag) {
        return switch (status) {
            case "未掌握" -> 0;
            case "遗忘" -> 1;
            case "待巩固" -> 2;
            case "已掌握" -> "粗心".equals(flag) ? 3 : 4;
            default -> 5;
        };
    }

    /** 知识点历史：按知识点给出周度证据、观察流水、状态变更与结论发现。 */
    List<WeeklyStudyReport.PointHistory> histories(List<WeeklyStudyReport.Answer> answers, LocalDate week) {
        var grouped = new LinkedHashMap<WeeklyStudyReport.PointKey, List<WeeklyStudyReport.Answer>>();
        var chronological = new ArrayList<>(answers);
        Collections.reverse(chronological);
        for (var answer : chronological) {
            for (String name : answer.points().stream()
                    .map(com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment::name).distinct().toList()) {
                grouped.computeIfAbsent(new WeeklyStudyReport.PointKey(answer.subject(), name), ignored -> new ArrayList<>())
                        .add(answer);
            }
        }
        return grouped.entrySet().stream().map(entry -> history(entry.getKey(), entry.getValue(), week)).toList();
    }

    private WeeklyStudyReport.PointHistory history(WeeklyStudyReport.PointKey key, List<WeeklyStudyReport.Answer> rows,
                                                   LocalDate week) {
        var seen = new HashSet<String>();
        var independent = new LinkedHashMap<String, WeeklyStudyReport.Answer>();
        var run = new ArrayList<WeeklyStudyReport.Answer>();
        var changes = new ArrayList<WeeklyStudyReport.Change>();
        var observations = new ArrayList<WeeklyStudyReport.Observation>();
        WeeklyStudyReport.Answer firstWrong = null;
        Boolean previousCorrect = null;
        String status = "证据不足";
        for (var row : rows) {
            String identity = row.identity();
            observations.add(row.observation(!seen.add(identity)));
            if (!row.assessed() || independent.putIfAbsent(identity, row) != null) continue;
            if (row.wrong() && firstWrong == null) firstWrong = row;
            // 只有连续两次结论一致才推进状态，单次作答不足以改变掌握结论。
            if (!Objects.equals(previousCorrect, row.correct())) run.clear();
            previousCorrect = row.correct();
            run.add(row);
            if (run.size() < 2) continue;
            String next = row.correct() ? "基本掌握" :
                    ("基本掌握".equals(status) || "掌握有波动".equals(status) ? "掌握有波动" : "待巩固");
            if (!next.equals(status)) {
                status = next;
                Long days = row.correct() && firstWrong != null
                        ? ChronoUnit.DAYS.between(firstWrong.time().toLocalDate(), row.time().toLocalDate()) : null;
                var proof = new ArrayList<>(metrics.evidence(run.subList(run.size() - 2, run.size()), 2));
                if (days != null) proof.add(0, firstWrong.evidence());
                changes.add(new WeeklyStudyReport.Change(row.time(), status, days, proof));
            }
        }
        var weeks = new ArrayList<WeeklyStudyReport.WeekEvidence>();
        for (int offset = 5; offset >= 0; offset--) {
            LocalDate start = week.minusWeeks(offset);
            var window = metrics.inPeriod(rows, start, start.plusDays(6));
            weeks.add(new WeeklyStudyReport.WeekEvidence(start, metrics.correct(window),
                    metrics.graded(window) - metrics.correct(window),
                    (int) window.stream().filter(WeeklyStudyReport.Answer::blank).count(),
                    (int) window.stream().filter(a -> !a.blank() && !a.assessed()).count(),
                    (int) window.stream().filter(a -> a.assessed() || a.blank())
                            .map(WeeklyStudyReport.Answer::identity).distinct().count()));
        }
        var findings = findings(independent.values().stream().toList(), rows, status, changes);
        return new WeeklyStudyReport.PointHistory(key.subject() + "\u001f" + key.name(), key.name(), status, weeks,
                recent(observations, 40), recent(changes, 20), findings);
    }

    /** 只取尾部最近 limit 条，用于限制证据数组长度。 */
    private <T> List<T> recent(List<T> rows, int limit) {
        return List.copyOf(rows.subList(Math.max(0, rows.size() - limit), rows.size()));
    }

    /** 结论发现：把「状态波动、重复错因、难度落差、关联错题验证」转成可核对的提示语。 */
    private List<WeeklyStudyReport.Finding> findings(List<WeeklyStudyReport.Answer> rows,
                                                     List<WeeklyStudyReport.Answer> observations,
                                                     String status, List<WeeklyStudyReport.Change> changes) {
        var result = new ArrayList<WeeklyStudyReport.Finding>();
        var latest = recent(rows, 8);
        if ("掌握有波动".equals(status)) {
            result.add(new WeeklyStudyReport.Finding("曾达到基本掌握，之后有不同题连续答错。",
                    "先用一道同难度新题复测，再比较基础题和变式表现。", changes.get(changes.size() - 1).evidence()));
        }
        var causes = new LinkedHashMap<String, List<WeeklyStudyReport.Answer>>();
        for (var row : latest) {
            String cause = row.causeTag();
            if (row.wrong() && !WeeklyStudyReport.UNCLASSIFIED.equals(cause) && !"其他".equals(cause)) {
                causes.computeIfAbsent(cause, ignored -> new ArrayList<>()).add(row);
            }
        }
        causes.forEach((cause, matches) -> {
            if (matches.size() >= 2) result.add(new WeeklyStudyReport.Finding("不同题反复记录为「" + cause + "」。",
                    "对照对应题目的具体错步，再用一道只考该步骤的新题验证。", metrics.evidence(matches, 4)));
        });
        var basic = latest.stream().filter(a -> a.correct() && a.difficulty() != null && a.difficulty() == 1).toList();
        var harder = latest.stream().filter(a -> a.wrong() && a.difficulty() != null && a.difficulty() > 1).toList();
        if (basic.size() >= 2 && harder.size() >= 2) {
            var proof = new ArrayList<>(metrics.evidence(basic, 2));
            proof.addAll(metrics.evidence(harder, 2));
            result.add(new WeeklyStudyReport.Finding("基础难度练习答对，较高难度练习出现错误。",
                    "用同知识点的基础题和变式题各一道，检查条件变化后能否独立完成。", proof));
        }
        var wrongSources = new LinkedHashMap<List<String>, WeeklyStudyReport.Answer>();
        for (var row : observations) {
            if (row.wrong()) wrongSources.put(List.of(row.evidence().practiceId(), row.evidence().questionId()), row);
        }
        for (var row : recent(observations, 12)) {
            if (!row.assessed() || row.sourcePractice() == null || row.sourceQuestion() == null) continue;
            var original = wrongSources.get(List.of(row.sourcePractice(), row.sourceQuestion()));
            if (original == null || !original.time().isBefore(row.time()) || original.identity().equals(row.identity())) continue;
            result.add(new WeeklyStudyReport.Finding(row.correct() ? "关联错题之后，同知识点新题答对。" : "关联错题之后，同知识点新题仍错。",
                    "用另一道无提示的新题确认，留意原题和新题的错步是否相同。",
                    List.of(original.evidence(), row.evidence())));
        }
        return result;
    }
}
