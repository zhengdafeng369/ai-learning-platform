package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;

import java.util.EnumSet;
import java.util.Map;

public record PackageBenefits(Map<Feature, Integer> monthly) {
    public enum Feature { GRADING, SIMILAR, ASSEMBLY, RECOGNITION }
    private static final Map<String, EnumSet<Feature>> ALLOWED = Map.of(
            "STUDENT", EnumSet.of(Feature.GRADING, Feature.SIMILAR),
            "TEACHER", EnumSet.of(Feature.GRADING, Feature.ASSEMBLY, Feature.RECOGNITION),
            "INSTITUTION", EnumSet.noneOf(Feature.class));

    public void validate(String audience) {
        var available = ALLOWED.get(audience);
        if (available == null || monthly == null || monthly.entrySet().stream().anyMatch(entry ->
                !available.contains(entry.getKey()) || entry.getValue() == null
                        || entry.getValue() < 0 || entry.getValue() > 100000))
            throw new BusinessException("请为适用功能填写 0 至 100000 的月额度");
    }

    Integer limit(Feature feature) {
        return monthly == null ? null : monthly.get(feature);
    }

    public String version() {
        return monthly == null ? null : java.util.UUID.nameUUIDFromBytes(new java.util.TreeMap<>(monthly).toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
}
