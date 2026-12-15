package com.ai.learning.modules.practice.dto;

import java.util.List;

/**
 * 全学科分层画像：只放各学科都成立的能力，供学情报告内嵌输出。
 * <p>
 * 与英语专属的 {@code EnglishProfile} 分开维护：词汇阻塞度、作文批改等英语独有的信号
 * 不进入本结构，避免把学科专属口径伪装成通用能力。
 * <p>
 * 口径：题型与难度分布取报告周期，知识点稳定度跨周期累计最近作答，
 * 与英语画像的同名字段保持一致，便于两套字段对账。
 */
public record LevelProfile(String level, String confidence, Thresholds thresholds,
                           List<TypeRate> typeRates, List<DifficultyPoint> difficultyCurve,
                           Stability stability, String stabilityScope, Sample sample,
                           List<String> subjects) {
    /** 本次判定实际生效的阈值，随响应下发，便于前端解释口径与后续按学科标定后对账。 */
    public record Thresholds(int minValid, int minLevelSamples, int highConfidenceSample,
                             int weakRateBelow, int advancedRateAtLeast,
                             int stabilityWindow, int stabilityMin) {}

    public record TypeRate(int type, int graded, int correct, int rate) {}

    public record DifficultyPoint(int level, int graded, int correct, int rate) {}

    public record Stability(int stable, int unstable, int insufficient) {}

    public record Sample(int graded, int wrong) {}
}
