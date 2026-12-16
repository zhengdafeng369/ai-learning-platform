package com.ai.learning.framework.common;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 年级目录：小学 / 初中 / 高中三段共 12 个组合值，例如「小学三年级」「初中一年级」。
 * 注册与学生导入都走这里，避免多处常量各写一份而漂移。
 */
public final class GradeCatalog {

    /** 学段 → 该学段下的年级组合值，供注册、导入与下拉选项统一取值。 */
    public static final Map<String, List<String>> STAGES = Map.of(
            "小学", List.of("小学一年级", "小学二年级", "小学三年级", "小学四年级", "小学五年级", "小学六年级"),
            "初中", List.of("初中一年级", "初中二年级", "初中三年级"),
            "高中", List.of("高中一年级", "高中二年级", "高中三年级"));

    /** 全部 12 个合法年级组合值，用于校验入参是否落在目录内。 */
    public static final Set<String> GRADES = Set.copyOf(
            STAGES.values().stream().flatMap(List::stream).toList());

    /** 旧写法（一年级、初一、高一）与组合值的对应关系，用于存量数据与历史导入模板。 */
    private static final Map<String, String> LEGACY = Map.ofEntries(
            Map.entry("一年级", "小学一年级"), Map.entry("二年级", "小学二年级"),
            Map.entry("三年级", "小学三年级"), Map.entry("四年级", "小学四年级"),
            Map.entry("五年级", "小学五年级"), Map.entry("六年级", "小学六年级"),
            Map.entry("初一", "初中一年级"), Map.entry("初二", "初中二年级"), Map.entry("初三", "初中三年级"),
            Map.entry("高一", "高中一年级"), Map.entry("高二", "高中二年级"), Map.entry("高三", "高中三年级"));

    /** 知识库与教材使用的年级写法：小学「一年级」、初中「七年级」、高中「高一」。 */
    private static final Map<String, String> KNOWLEDGE_LABELS = Map.ofEntries(
            Map.entry("小学一年级", "一年级"), Map.entry("小学二年级", "二年级"),
            Map.entry("小学三年级", "三年级"), Map.entry("小学四年级", "四年级"),
            Map.entry("小学五年级", "五年级"), Map.entry("小学六年级", "六年级"),
            Map.entry("初中一年级", "七年级"), Map.entry("初中二年级", "八年级"), Map.entry("初中三年级", "九年级"),
            Map.entry("高中一年级", "高一"), Map.entry("高中二年级", "高二"), Map.entry("高中三年级", "高三"));

    private static final Map<String, String> KNOWLEDGE_TO_GRADE = KNOWLEDGE_LABELS.entrySet().stream()
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));

    /** 班级与课程历史上使用的编码，统一转换为组合值。 */
    public static final Map<String, String> CODES = Map.ofEntries(
            Map.entry("G1", "小学一年级"), Map.entry("G2", "小学二年级"), Map.entry("G3", "小学三年级"),
            Map.entry("G4", "小学四年级"), Map.entry("G5", "小学五年级"), Map.entry("G6", "小学六年级"),
            Map.entry("C1", "初中一年级"), Map.entry("C2", "初中二年级"), Map.entry("C3", "初中三年级"),
            Map.entry("H1", "高中一年级"), Map.entry("H2", "高中二年级"), Map.entry("H3", "高中三年级"));

    private GradeCatalog() {
    }

    /** 旧写法统一成组合值；已经是组合值或为空时原样返回。 */
    public static String normalize(String grade) {
        if (grade == null) return null;
        String value = grade.trim();
        if (value.isEmpty()) return null;
        if (LEGACY.containsKey(value)) return LEGACY.get(value);
        if (CODES.containsKey(value)) return CODES.get(value);
        if ("PRIMARY_5".equals(value)) return "小学五年级";
        return value;
    }

    /** 组合值转换成知识库与教材的写法：初中二年级 → 八年级，高中一年级 → 高一。 */
    public static String knowledgeLabel(String grade) {
        String value = normalize(grade);
        return value == null ? null : KNOWLEDGE_LABELS.getOrDefault(value, value);
    }

    /** 知识库与教材的写法转换回组合值：八年级 → 初中二年级，高三 → 高中三年级。 */
    public static String fromKnowledgeLabel(String label) {
        if (label == null) return null;
        String value = label.trim();
        if (value.isEmpty()) return null;
        return KNOWLEDGE_TO_GRADE.getOrDefault(value, normalize(value));
    }
}
