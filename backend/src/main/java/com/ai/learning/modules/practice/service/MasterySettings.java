package com.ai.learning.modules.practice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 知识点掌握度的可调阈值，统一由 application.yml 的 practice.mastery 配置。 */
@Component
public class MasterySettings {
    /** 参与统计的回看天数。 */
    @Value("${practice.mastery.window-days:180}")
    int windowDays;
    /** 加权正确率的时间衰减参考天数。 */
    @Value("${practice.mastery.decay-days:60}")
    int decayDays;
    /** 少于该题数不下掌握结论。 */
    @Value("${practice.mastery.min-samples:2}")
    int minSamples;
    /** 加权正确率低于该值为未掌握。 */
    @Value("${practice.mastery.weak-rate:0.6}")
    double weakRate;
    /** 加权正确率达到该值才算已掌握。 */
    @Value("${practice.mastery.mastered-rate:0.85}")
    double masteredRate;
    /** 最近一次答错且距统计截止日不足该天数，判为粗心。 */
    @Value("${practice.mastery.careless-days:14}")
    int carelessDays;
    /** 最近一次答错且距统计截止日达到该天数，判为遗忘。 */
    @Value("${practice.mastery.forget-days:45}")
    int forgetDays;
}
