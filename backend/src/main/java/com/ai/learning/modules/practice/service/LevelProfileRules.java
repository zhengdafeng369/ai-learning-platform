package com.ai.learning.modules.practice.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分层判定规则：阈值解析与三档判定，不依赖数据库与 Spring，便于单测。
 * <p>
 * 判定线与英语画像的现有口径一致，保证英语报告切到通用字段后结论不变；
 * 学科差异只体现在 overrides 覆盖的两条判定线，样本门槛保持全局一致。
 */
public final class LevelProfileRules {
    private LevelProfileRules() {
    }

    /** 某学科本次生效的阈值。 */
    public record Rules(int minValid, int minLevelSamples, int highConfidenceSample,
                        int weakRateBelow, int advancedRateAtLeast,
                        int stabilityWindow, int stabilityMin) {}

    /** 单个难度的样本量与正确率。 */
    public record LevelStat(int samples, int rate) {}

    /** 参与分层的学科白名单：去掉空白项与重复项，保持配置顺序。 */
    public static List<String> subjects(LevelProfileSettings settings) {
        var result = new ArrayList<String>();
        for (String item : String.valueOf(settings.subjects).split(",")) {
            String code = item.strip();
            if (!code.isEmpty() && !result.contains(code)) {
                result.add(code);
            }
        }
        return List.copyOf(result);
    }

    /** 解析 overrides（学科=简单题下限/中档题下限）；格式不对的项直接忽略，回退默认值。 */
    public static Map<String, int[]> overrides(LevelProfileSettings settings) {
        var parsed = new LinkedHashMap<String, int[]>();
        for (String item : String.valueOf(settings.overrides).split("[,;]")) {
            String entry = item.strip();
            int eq = entry.indexOf('=');
            int slash = entry.indexOf('/');
            if (eq <= 0 || slash <= eq) {
                continue;
            }
            try {
                String subject = entry.substring(0, eq).strip();
                int weak = Integer.parseInt(entry.substring(eq + 1, slash).strip());
                int advanced = Integer.parseInt(entry.substring(slash + 1).strip());
                if (subject.isEmpty() || weak <= 0 || weak >= 100 || advanced <= 0 || advanced > 100) {
                    continue;
                }
                parsed.put(subject, new int[]{weak, advanced});
            } catch (NumberFormatException ignored) {
                // 配置写错不应让报告失败，按默认值处理。
            }
        }
        return parsed;
    }

    /** 取某学科生效的阈值：没有覆盖就用默认判定线。 */
    public static Rules resolve(LevelProfileSettings settings, String subject) {
        int weak = settings.weakRateBelow;
        int advanced = settings.advancedRateAtLeast;
        int[] override = subject == null ? null : overrides(settings).get(subject.strip());
        if (override != null) {
            weak = override[0];
            advanced = override[1];
        }
        return new Rules(settings.minValid, settings.minLevelSamples, settings.highConfidenceSample,
                weak, advanced, settings.stabilityWindow, settings.stabilityMin);
    }

    /**
     * 三档判定：有效作答不足或任一难度样本不足都不下结论；
     * 简单题掉队判弱，中档题稳过判强，其余归中等。
     */
    public static String level(Rules rules, int graded, Map<Integer, LevelStat> levels) {
        if (graded < rules.minValid()) {
            return "unknown";
        }
        if (!List.of(1, 2, 3).stream().allMatch(level -> enough(rules, levels.get(level)))) {
            return "unknown";
        }
        if (levels.get(1).rate() < rules.weakRateBelow()) {
            return "weak";
        }
        if (levels.get(2).rate() >= rules.advancedRateAtLeast()) {
            return "advanced";
        }
        return "middle";
    }

    /** 置信度：样本足够且三个难度都有样本才算高。 */
    public static String confidence(Rules rules, int graded, Map<Integer, LevelStat> levels) {
        if (graded < rules.minValid()) {
            return "low";
        }
        boolean everyLevel = List.of(1, 2, 3).stream().allMatch(level -> enough(rules, levels.get(level)));
        return graded >= rules.highConfidenceSample() && everyLevel ? "high" : "medium";
    }

    /** 该难度样本是否足够参与判定。 */
    public static boolean enough(Rules rules, LevelStat stat) {
        return stat != null && stat.samples() >= rules.minLevelSamples();
    }

    /** 正确率取整百分比，分母为 0 时给 0。 */
    public static int rate(int correct, int total) {
        return total <= 0 ? 0 : (int) Math.round(correct * 100d / total);
    }
}
