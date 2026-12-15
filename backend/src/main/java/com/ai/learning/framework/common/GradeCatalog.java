package com.ai.learning.framework.common;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 年级目录：小学 / 初中 / 高中三段共 12 个组合值，例如「小学三年级」「初中一年级」。
 * 注册与学生导入都走这里，避免多处常量各写一份而漂移。
 */
public final class GradeCatalog {

    public static final Map<String, List<String>> STAGES = Map.of(
            "小学", List.of("小学一年级", "小学二年级", "小学三年级", "小学四年级", "小学五年级", "小学六年级"),
            "初中", List.of("初中一年级", "初中二年级", "初中三年级"),
            "高中", List.of("高中一年级", "高中二年级", "高中三年级"));

    public static final Set<String> GRADES = Set.copyOf(
            STAGES.values().stream().flatMap(List::stream).toList());

    /** 旧写法（一年级、初一、高一）与组合值的对应关系，用于存量数据与历史导入模板。 */
    private static final Map<String, String> LEGACY = Map.ofEntries(
            Map.entry("一年级", "小学一年级"), Map.entry("二年级", "小学二年级"),
            Map.entry("三年级", "小学三年级"), Map.entry("四年级", "小学四年级"),
            Map.entry("五年级", "小学五年级"), Map.entry("六年级", "小学六年级"),
            Map.entry("初一", "初中一年级"), Map.entry("初二", "初中二年级"), Map.entry("初三", "初中三年级"),
            Map.entry("高一", "高中一年级"), Map.entry("高二", "高中二年级"), Map.entry("高三", "高中三年级"));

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
}
