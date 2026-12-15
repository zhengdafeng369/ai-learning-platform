package com.ai.learning.modules.practice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 全学科分层画像的可调阈值，统一由 application.yml 的 practice.level-profile 配置。
 * <p>
 * 默认值与英语画像现有的判定线一致，这样英语报告切到通用字段后结论不变；
 * 其它学科的判定线通过 overrides 覆盖，未配置的学科一律回退默认值。
 */
@Component
public class LevelProfileSettings {
    /** 有效作答少于该题数不下分层结论。 */
    @Value("${practice.level-profile.min-valid:8}")
    int minValid;
    /** 单难度样本下限：任一难度不足该题数即不下结论。 */
    @Value("${practice.level-profile.min-level-samples:3}")
    int minLevelSamples;
    /** 高置信度所需的有效作答量。 */
    @Value("${practice.level-profile.high-confidence-sample:30}")
    int highConfidenceSample;
    /** 简单题正确率低于该值判为基础薄弱。 */
    @Value("${practice.level-profile.weak-rate-below:70}")
    int weakRateBelow;
    /** 中档题正确率达到该值判为进阶。 */
    @Value("${practice.level-profile.advanced-rate-at-least:90}")
    int advancedRateAtLeast;
    /** 稳定度取每个知识点最近几次作答。 */
    @Value("${practice.level-profile.stability-window:5}")
    int stabilityWindow;
    /** 稳定度最低样本，低于该值记为样本不足。 */
    @Value("${practice.level-profile.stability-min:3}")
    int stabilityMin;
    /**
     * 参与分层的学科白名单，逗号分隔。
     * 不在白名单内的学科不输出 layerProfile，避免把演示或未知学科算进全科口径。
     */
    @Value("${practice.level-profile.subjects:JHighSchool_English,SHighSchool_English,SHighSchool_Math,SHighSchool_Chinese}")
    String subjects;
    /**
     * 按学科覆盖判定线，格式 {@code 学科=简单题下限/中档题下限}，多项用逗号分隔。
     * 例如 {@code SHighSchool_Chinese=78/93}；写错或为空的项按默认值处理。
     */
    @Value("${practice.level-profile.overrides:}")
    String overrides;
}
