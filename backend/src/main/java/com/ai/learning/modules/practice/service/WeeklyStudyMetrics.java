package com.ai.learning.modules.practice.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 学情报告的基础统计层：分布、汇总、基线、错因与趋势，只做纯内存计算，不访问数据库。
 *
 * <p>从 {@link WeeklyStudyReport} 拆出，所有方法入参都是已归一化的作答行
 * （{@link WeeklyStudyReport.Answer}），因此可以脱离数据库做单元测试。
 * 知识点掌握度与知识点历史涉及状态机推进，单独放在 {@link KnowledgeMasteryReport}。</p>
 *
 * <p>口径约定：
 * <ul>
 *   <li>已批改（graded）= 有明确对错且非空白的作答，见 {@link WeeklyStudyReport.Answer#assessed()}</li>
 *   <li>正确率 = 正确题数 / (已批改题数 + 未作答题数)，空白题计入分母</li>
 * </ul>
 */
class WeeklyStudyMetrics {

    /**
     * 知识点趋势：按知识点聚合每次作答的观察结果，并给出复杂度分层分布。
     *
     * <p>同一知识点同一小题来自不同试卷时，若结论不一致则记为 uncertain，
     * 避免把一次误判当成稳定结论。</p>
     */
    List<WeeklyStudyReport.PointTrend> pointTrends(List<WeeklyStudyReport.Answer> answers, LocalDate start) {
        var observations = new LinkedHashMap<String, Map<List<String>, WeeklyStudyReport.PointObservation>>();
        var names = new LinkedHashMap<String, String>();
        for (WeeklyStudyReport.Answer answer : answers) {
            for (var point : answer.pointEvidence()) {
                if (point.knowledgeId().isBlank()) continue;
                names.putIfAbsent(point.knowledgeId(), point.name());
                String outcome = answer.blank() ? "blank" : answer.assessed() ? point.outcome() : "uncertain";
                var key = List.of(answer.evidence().practiceId(), answer.evidence().questionId(), point.subquestion());
                var items = observations.computeIfAbsent(point.knowledgeId(), ignored -> new LinkedHashMap<>());
                var observation = new WeeklyStudyReport.PointObservation(answer.time(), outcome, point.subquestion(),
                        point.basis(), point.complexity(), answer.evidence());
                items.merge(key, observation, (first, second) -> first.outcome().equals(second.outcome()) ? first
                        : new WeeklyStudyReport.PointObservation(answer.time(), "uncertain", point.subquestion(), "", null,
                                answer.evidence()));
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
                return new WeeklyStudyReport.ComplexityResult(level, correct + wrong, correct, blank,
                        group.size() - correct - wrong - blank);
            }).toList();
            return new WeeklyStudyReport.PointTrend(entry.getKey(), names.get(entry.getKey()), rows, distribution);
        }).toList();
    }

    /** 按认知复杂度（cognitive_complexity，1~3）分层的对错分布。 */
    List<WeeklyStudyReport.ComplexityResult> complexityResults(List<WeeklyStudyReport.Answer> answers) {
        return distribution(answers, WeeklyStudyReport.Answer::complexity);
    }

    /** 按题目难度（difficulty，1 简单 / 2 中等 / 3 困难）分组统计对错；未标注难度单列为 0。 */
    List<WeeklyStudyReport.ComplexityResult> difficultyResults(List<WeeklyStudyReport.Answer> answers) {
        return distribution(answers, WeeklyStudyReport.Answer::difficulty);
    }

    /**
     * 分层统计的公共实现：把作答按 1/2/3 分层，缺失或越界统一归到 0 层。
     *
     * @param levelOf 从作答行取出分层值的函数
     */
    private List<WeeklyStudyReport.ComplexityResult> distribution(List<WeeklyStudyReport.Answer> answers,
                                                                  java.util.function.Function<WeeklyStudyReport.Answer, Integer> levelOf) {
        var byLevel = answers.stream().collect(java.util.stream.Collectors.groupingBy(answer -> {
            Integer level = levelOf.apply(answer);
            return level != null && level >= 1 && level <= 3 ? level : 0;
        }));
        return List.of(1, 2, 3, 0).stream().map(level -> {
            var rows = byLevel.getOrDefault(level, List.of());
            int assessed = graded(rows);
            int blank = (int) rows.stream().filter(WeeklyStudyReport.Answer::blank).count();
            return new WeeklyStudyReport.ComplexityResult(level, assessed, correct(rows), blank,
                    rows.size() - assessed - blank);
        }).toList();
    }

    /** 近 8 周趋势：每周整体与分科的题量、正确数，供前端绘制折线图。 */
    List<WeeklyStudyReport.WeekTrend> weeklyTrend(List<WeeklyStudyReport.Answer> answers, LocalDate endWeek) {
        List<WeeklyStudyReport.WeekTrend> result = new ArrayList<>();
        for (int offset = 7; offset >= 0; offset--) {
            LocalDate from = endWeek.minusWeeks(offset);
            LocalDate to = from.plusWeeks(1).minusDays(1);
            var rows = inPeriod(answers, from, to);
            var bySubject = rows.stream().filter(a -> a.subject() != null)
                    .collect(java.util.stream.Collectors.groupingBy(WeeklyStudyReport.Answer::subject));
            var subjects = bySubject.entrySet().stream()
                    .sorted(java.util.Map.Entry.comparingByKey())
                    .map(entry -> new WeeklyStudyReport.SubjectTrend(entry.getKey(), graded(entry.getValue()),
                            correct(entry.getValue()),
                            (int) entry.getValue().stream().filter(WeeklyStudyReport.Answer::blank).count()))
                    .toList();
            result.add(new WeeklyStudyReport.WeekTrend(from, to, graded(rows), correct(rows),
                    (int) rows.stream().filter(WeeklyStudyReport.Answer::blank).count(), subjects));
        }
        return result;
    }

    /** 闭区间筛选：作答日期落在 [from, to] 内。 */
    List<WeeklyStudyReport.Answer> inPeriod(List<WeeklyStudyReport.Answer> answers, LocalDate from, LocalDate to) {
        return answers.stream().filter(a -> between(a.time().toLocalDate(), from, to)).toList();
    }

    private boolean between(LocalDate date, LocalDate from, LocalDate to) {
        return !date.isBefore(from) && !date.isAfter(to);
    }

    /** 周期汇总：试卷数、有结果试卷数、已批改/正确/错误/空白/未判定题数。 */
    WeeklyStudyReport.Period summarize(LocalDate from, LocalDate to,
                                       List<WeeklyStudyReport.Paper> papers,
                                       List<WeeklyStudyReport.Answer> answers) {
        int count = (int) papers.stream().filter(p -> between(p.time().toLocalDate(), from, to)).count();
        int graded = graded(answers);
        int correct = correct(answers);
        int blank = (int) answers.stream().filter(WeeklyStudyReport.Answer::blank).count();
        int withResults = (int) answers.stream().map(a -> a.evidence().practiceId()).distinct().count();
        return new WeeklyStudyReport.Period(from, to, count, withResults, graded, correct, graded - correct, blank,
                answers.size() - graded - blank);
    }

    int graded(List<WeeklyStudyReport.Answer> answers) {
        return (int) answers.stream().filter(WeeklyStudyReport.Answer::assessed).count();
    }

    int correct(List<WeeklyStudyReport.Answer> answers) {
        return (int) answers.stream().filter(a -> a.assessed() && a.correct()).count();
    }

    /**
     * 基线对比：学生本期正确率挂到自身上期、同班同周期均值和阶段目标上。
     * 班均与本报告同一口径（correct / (graded + blank)），班级或样本不足时不给班均。
     *
     * @param classTotals {@code {人数, 已批改, 正确, 空白}}，无班级或样本不足时为 null
     */
    WeeklyStudyReport.Baseline baseline(WeeklyStudyReport.Period current, WeeklyStudyReport.Period previous,
                                        int[] classTotals) {
        Integer currentRate = rate(current.correct(), current.graded() + current.blank());
        Integer previousRate = rate(previous.correct(), previous.graded() + previous.blank());
        if (classTotals == null) {
            return new WeeklyStudyReport.Baseline(currentRate, previousRate, null, null,
                    WeeklyStudyReport.TARGET_RATE, false);
        }
        return new WeeklyStudyReport.Baseline(currentRate, previousRate, rate(classTotals[2], classTotals[1] + classTotals[3]),
                classTotals[0], WeeklyStudyReport.TARGET_RATE, true);
    }

    private Integer rate(int correct, int total) {
        return total <= 0 ? null : (int) Math.round(correct * 100d / total);
    }

    /** 错因分布：按固定标签统计本期与上期次数，按本期次数降序。 */
    List<WeeklyStudyReport.Cause> causes(List<WeeklyStudyReport.Answer> previous, List<WeeklyStudyReport.Answer> current) {
        // 与批改写回的固定标签保持一致；人工改判和旧数据都会归一到这五个标签。
        var labels = new ArrayList<>(WeeklyStudyReport.REASON_TAGS);
        labels.add("其他");
        labels.add(WeeklyStudyReport.UNCLASSIFIED);
        return labels.stream().map(name -> {
            var now = current.stream().filter(a -> a.wrong() && a.causeTag().equals(name)).toList();
            var past = previous.stream().filter(a -> a.wrong() && a.causeTag().equals(name)).toList();
            return new WeeklyStudyReport.Cause(name, past.size(), now.size(),
                    evidence(java.util.stream.Stream.concat(now.stream(), past.stream()).toList(), 12));
        }).filter(c -> c.current() > 0 || c.previous() > 0)
                .sorted(Comparator.comparingInt(WeeklyStudyReport.Cause::current).reversed()
                        .thenComparing(Comparator.comparingInt(WeeklyStudyReport.Cause::previous).reversed())
                        .thenComparing(WeeklyStudyReport.Cause::name))
                .toList();
    }

    /** 知识点对比：本期与历史掌握状态变化、难度分层与错题证据。 */
    List<WeeklyStudyReport.Point> points(List<WeeklyStudyReport.Answer> current, List<WeeklyStudyReport.Answer> previous,
                                         List<WeeklyStudyReport.Answer> historical) {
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
            int level = all.stream().filter(WeeklyStudyReport.Answer::wrong)
                    .map(WeeklyStudyReport.Answer::difficulty).filter(Objects::nonNull)
                    .mapToInt(Integer::intValue).min().orElseGet(() -> all.stream()
                            .map(WeeklyStudyReport.Answer::difficulty).filter(Objects::nonNull)
                            .mapToInt(Integer::intValue).min().orElse(1));
            String tier = level >= 3 ? "拓展" : level == 2 ? "进阶" : "基础";
            var mistakes = java.util.stream.Stream.concat(now.stream(), prior.stream())
                    .filter(WeeklyStudyReport.Answer::wrong).toList();
            return new WeeklyStudyReport.Point(key.subject() + "\u001f" + key.name(), key.name(), key.subject(), tier,
                    last.size(), correct(last), prior.size(), correct(prior), now.size(), correct(now),
                    oldStatus, newStatus, change, evidence(mistakes, 4));
        }).sorted(Comparator.comparingInt((WeeklyStudyReport.Point p) -> switch (p.tier()) {
                    case "基础" -> 0; case "进阶" -> 1; default -> 2; })
                .thenComparingInt(p -> masteryRank(p.currentStatus()))
                .thenComparing(Comparator.comparingInt(WeeklyStudyReport.Point::currentCount).reversed())
                .thenComparing(WeeklyStudyReport.Point::name).thenComparing(WeeklyStudyReport.Point::id)).toList();
    }

    /** 按「学科 + 知识点名称」聚合作答，只聚已批改的行。 */
    private Map<WeeklyStudyReport.PointKey, List<WeeklyStudyReport.Answer>> byPoint(List<WeeklyStudyReport.Answer> answers) {
        Map<WeeklyStudyReport.PointKey, List<WeeklyStudyReport.Answer>> result = new LinkedHashMap<>();
        for (WeeklyStudyReport.Answer answer : answers) {
            if (!answer.assessed()) continue;
            for (var point : answer.points()) {
                result.computeIfAbsent(new WeeklyStudyReport.PointKey(answer.subject(), point.name()),
                        ignored -> new ArrayList<>()).add(answer);
            }
        }
        return result;
    }

    /** 掌握结论：样本不足不下结论；正确率 ≥80% 为基本掌握，≥50% 为部分掌握。 */
    private String mastery(List<WeeklyStudyReport.Answer> answers) {
        if (answers.size() < 2) return "证据不足";
        int correct = correct(answers);
        if (correct * 100 >= answers.size() * 80) return "基本掌握";
        return correct * 2 >= answers.size() ? "部分掌握" : "待巩固";
    }

    private int masteryRank(String value) {
        return switch (value) { case "基本掌握" -> 3; case "部分掌握" -> 2; case "待巩固" -> 1; default -> 0; };
    }

    /** 证据去重并截断，避免同一题目重复出现在证据列表。 */
    List<WeeklyStudyReport.Evidence> evidence(List<WeeklyStudyReport.Answer> answers, int limit) {
        return answers.stream().map(WeeklyStudyReport.Answer::evidence).distinct().limit(limit).toList();
    }

    /** 最近一次试卷对比：与同科上一次有结果的试卷比较，给出错因与知识点改善的初步结论。 */
    WeeklyStudyReport.Latest latest(WeeklyStudyReport.Paper paper, List<WeeklyStudyReport.Answer> answers) {
        if (paper == null) return null;
        var now = answers.stream().filter(a -> a.evidence().practiceId().equals(paper.id())).toList();
        var subject = now.isEmpty() ? null : now.get(0).subject();
        String previousId = answers.stream().filter(a -> !a.evidence().practiceId().equals(paper.id())
                && Objects.equals(a.subject(), subject) && !a.time().isAfter(paper.time()) && a.assessed())
                .map(a -> a.evidence().practiceId()).findFirst().orElse(null);
        var past = answers.stream().filter(a -> a.evidence().practiceId().equals(previousId)).toList();
        int before = graded(past);
        int current = graded(now);
        var improvements = new ArrayList<>(causes(past, now).stream()
                .filter(c -> before > 0 && current > 0 && !WeeklyStudyReport.UNCLASSIFIED.equals(c.name())
                && (long) c.current() * before < (long) c.previous() * current)
                .limit(3).map(c -> c.name() + " " + c.previous() + "/" + before + " → " + c.current() + "/" + current + "（初步）")
                .toList());
        var priorPoints = byPoint(answers.stream().filter(a -> !a.evidence().practiceId().equals(paper.id())
                && !a.time().isAfter(paper.time())).toList());
        for (var entry : byPoint(now).entrySet()) {
            var baseline = priorPoints.getOrDefault(entry.getKey(), List.of()).stream().limit(8).toList();
            var latest = entry.getValue();
            if (!baseline.isEmpty() && correct(baseline) < baseline.size() && correct(latest) == latest.size()) {
                improvements.add(entry.getKey().name() + " 此前答对 " + correct(baseline) + "/" + baseline.size()
                        + "，本次 " + latest.size() + "/" + latest.size() + "（初步）");
            }
            if (improvements.size() >= 4) break;
        }
        return new WeeklyStudyReport.Latest(paper.id(), paper.title(), paper.time(), current, correct(now),
                current - correct(now), before, correct(past), improvements,
                evidence(now.stream().filter(WeeklyStudyReport.Answer::wrong).toList(), 4));
    }

    /** 试卷逐题观察：按试卷分组的作答流水，并附整卷末尾连续空白的提示。 */
    List<WeeklyStudyReport.PaperMap> paperMaps(List<WeeklyStudyReport.Answer> answers) {
        var papers = new LinkedHashMap<String, List<WeeklyStudyReport.Answer>>();
        for (var answer : answers) {
            papers.computeIfAbsent(answer.evidence().practiceId(), ignored -> new ArrayList<>()).add(answer);
        }
        return papers.values().stream().map(rows -> new WeeklyStudyReport.PaperMap(
                rows.get(0).evidence().practiceId(), rows.get(0).evidence().title(),
                rows.stream().map(a -> a.observation(false)).toList(), blankNotice(rows))).toList();
    }

    /**
     * 卷尾连续空白提示：至少 3 题连续空白，且前面存在已批改题目时才提示，
     * 避免整卷未做或卷尾正常收尾时产生噪声。
     */
    private String blankNotice(List<WeeklyStudyReport.Answer> rows) {
        int start = rows.size();
        while (start > 0 && rows.get(start - 1).blank()) start--;
        if (start == 0 || rows.size() - start < 3
                || rows.subList(0, start).stream().noneMatch(WeeklyStudyReport.Answer::assessed)) return "";
        return "卷尾连续 " + (rows.size() - start) + " 题记录为未作答，可核对作答时间和试卷安排。";
    }
}
