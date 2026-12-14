package com.ai.learning.modules.english.dto;

import java.util.List;

/**
 * 英语学科画像：只依赖既有作答记录的规则统计，数据不足时降级为 unknown，不给结论。
 * 题型、难度、样本量与错误密度取报告周期；稳定度取历史最近作答，口径由 stabilityScope 标明。
 * 字段与前端约定一致，数值统一由全局 Jackson 配置序列化为字符串。
 */
public record EnglishProfile(String level, String confidence, List<TypeRate> typeRates,
                             List<DifficultyCurve> difficultyCurve, Stability stability, String stabilityScope,
                             Sample sample, ErrorDensity errorDensity, String tagSource) {

    /** 分题型作答：rate = correct / (graded + blank)，四舍五入整数。 */
    public record TypeRate(int type, int graded, int correct, int rate) {}

    /** 分难度作答：difficulty 取 1 简单 / 2 中等 / 3 困难，口径同分题型。 */
    public record DifficultyCurve(int level, int graded, int correct, int rate) {}

    /** 知识点稳定度：按最近 5 次作答的对错序列分类计数，口径见 stabilityScope。 */
    public record Stability(int steady, int unstable, int insufficient) {}

    /** 样本量：graded 为有效作答，wrong 为其中的错题。 */
    public record Sample(int graded, int wrong) {}

    /**
     * 错误密度：只统计报告周期内的英语错题。
     * tagged 为能从 error_reason 归纳出类别的错题数（不含 unknown），untagged 为无法归类的错题数，
     * 两者之和等于 {@link Sample#wrong()}。三项密度按 tagged 归一，tagged 为 0 时统一返回 null，
     * 既避免除零，也不给出「0%」这种失真结论。
     */
    public record ErrorDensity(int tagged, int untagged, Integer vocabBlock, Integer morphWeak,
                               Integer collocWeak, Counts counts) {}

    /** 六类错误的条数，键与设计文档的码值一致。 */
    public record Counts(int spelling, int morphology, int collocation, int pos, int semantics, int unknown) {}
}
