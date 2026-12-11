package com.ai.learning.modules.practice;

import com.ai.learning.framework.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Locale;

/** 给各 AI 任务提供相同的学科识别规则及分阶段提示词。 */
public final class SubjectRules {
    private static final JsonNode RULES;
    static {
        try (var input = SubjectRules.class.getResourceAsStream("/subject-rules.json")) {
            RULES = new ObjectMapper().readTree(input);
        } catch (IOException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private static final java.util.List<String> PRIMARY = java.util.List.of("Chinese", "Math", "English");

    private SubjectRules() {}

    public static String discipline(String subject) {
        if (subject == null) return "";
        var text = subject.strip().toLowerCase(Locale.ROOT);
        var key = text.replaceFirst("^(?:primaryschool|[js]highschool)_", "");
        for (var entry = RULES.fields(); entry.hasNext(); ) {
            var item = entry.next();
            var name = item.getValue().path("name").asText();
            if (item.getKey().equalsIgnoreCase(key) || text.replaceFirst("^(小学|初中|高中)", "").equals(name))
                return item.getKey();
        }
        return switch (text.replaceFirst("^(小学|初中|高中)", "")) {
            case "政治", "思想政治", "道德与法治" -> "Politics";
            default -> "";
        };
    }

    public static java.util.List<String> subjectCodes(String category) {
        String key = discipline(category);
        if (key.isEmpty()) throw new BusinessException("请选择支持的学科");
        var names = key.equals("Politics") ? java.util.List.of("政治", "思想政治", "道德与法治")
                : java.util.List.of(RULES.path(key).path("name").asText());
        var codes = new java.util.ArrayList<>(java.util.List.of(key, "JHighSchool_" + key, "SHighSchool_" + key));
        if (PRIMARY.contains(key)) codes.add("PrimarySchool_" + key);
        for (String name : names) {
            codes.addAll(java.util.List.of(name, "初中" + name, "高中" + name));
            if (PRIMARY.contains(key)) codes.add("小学" + name);
        }
        return codes;
    }

    public static String schoolSubject(String subject) {
        var key = discipline(subject);
        if (key.isEmpty()) throw new BusinessException("请选择支持的学科");
        String value = subject.strip().toLowerCase(Locale.ROOT);
        if (value.startsWith("primaryschool_") || value.startsWith("小学")) {
            if (!PRIMARY.contains(key)) throw new BusinessException("请选择小学支持的学科");
            return "PrimarySchool_" + key;
        }
        return (value.startsWith("shighschool_") || value.startsWith("高中") ? "SHighSchool_" : "JHighSchool_") + key;
    }

    public static java.util.List<String> stageSubjectCodes(String stage) {
        return switch (stage) {
            case "PrimarySchool" -> PRIMARY.stream().map(key -> stage + "_" + key).toList();
            case "JHighSchool", "SHighSchool" -> {
                var codes = new java.util.ArrayList<String>();
                RULES.fieldNames().forEachRemaining(key -> codes.add(stage + "_" + key));
                yield codes;
            }
            default -> throw new BusinessException("请选择支持的学段");
        };
    }

    public static String prompt(String subject, String task) {
        var key = discipline(subject);
        if (key.isEmpty()) return "";
        var rule = RULES.path(key);
        return "【" + rule.path("name").asText() + "专项要求】" + rule.path(task).asText() + "\n";
    }
}
