package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;

import java.util.EnumSet;
import java.util.Map;

/**
 * 套餐权益快照：功能 → 每月可用额度，随缴费记录一起入库。
 * <p>
 * 不同收费对象可配置的功能不同（学生只能批改与相似题，教师还能组卷与识别，机构不享受个人额度），
 * 校验在发布套餐时完成。{@link #version()} 由内容哈希生成，用于判断套餐是否变化、前端缓存是否需要刷新。
 *
 * @param monthly 功能到月额度的映射，null 表示未配置权益（沿用旧规则不计额度）
 */
public record PackageBenefits(Map<Feature, Integer> monthly) {
    /** 受套餐额度控制的 AI 功能。 */
    public enum Feature { GRADING, SIMILAR, ASSEMBLY, RECOGNITION }
    private static final Map<String, EnumSet<Feature>> ALLOWED = Map.of(
            "STUDENT", EnumSet.of(Feature.GRADING, Feature.SIMILAR),
            "TEACHER", EnumSet.of(Feature.GRADING, Feature.ASSEMBLY, Feature.RECOGNITION),
            "INSTITUTION", EnumSet.noneOf(Feature.class));

    /**
     * 校验权益配置是否符合该收费对象允许的功能范围与额度上限（0–100000）。
     *
     * @param audience 收费对象类型
     */
    public void validate(String audience) {
        var available = ALLOWED.get(audience);
        if (available == null || monthly == null || monthly.entrySet().stream().anyMatch(entry ->
                !available.contains(entry.getKey()) || entry.getValue() == null
                        || entry.getValue() < 0 || entry.getValue() > 100000))
            throw new BusinessException("请为适用功能填写 0 至 100000 的月额度");
    }

    /**
     * 取某功能的月额度。
     *
     * @param feature 功能
     * @return 额度；未配置该功能时返回 null，表示不受套餐限制
     */
    Integer limit(Feature feature) {
        return monthly == null ? null : monthly.get(feature);
    }

    /**
     * 生成权益内容指纹：内容相同则版本相同，可用于缓存与变更检测。
     *
     * @return 版本号；未配置权益时返回 null
     */
    public String version() {
        return monthly == null ? null : java.util.UUID.nameUUIDFromBytes(new java.util.TreeMap<>(monthly).toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
}
