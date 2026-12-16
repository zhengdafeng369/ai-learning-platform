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

    /**
     * 把任意写法的学科标识归一化成规则文件的键（如 Math / Chinese / Politics）。
     *
     * <p>识别顺序：先按去学段前缀后的英文键匹配，再按规则文件里的中文名匹配，最后兜底政治类别名。
     * 无法识别时返回空串（不抛异常），由调用方决定是否拒绝。</p>
     */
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

    /**
     * 把一个学科大类展开成库中可能出现的全部学科编码/别名，用于 SQL 的 IN 过滤。
     *
     * <p>结果包含英文键、J/SHighSchool 前缀、小学（仅语文数学英语）以及中文别名（含「初中」「高中」前缀），
     * 目的是兼容历史数据的多种写法。学科无法识别时抛业务异常。
     */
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

    /**
     * 归一化成带学段的标准学科编码：小学仅支持语文/数学/英语，其余默认初中（JHighSchool_）。
     *
     * @throws BusinessException 学科无法识别，或小学阶段传入了不支持的学科
     */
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

    /**
     * 按学段列出全部学科编码：小学只含语文/数学/英语，初高中覆盖规则文件中的全部学科。
     *
     * @param stage PrimarySchool / JHighSchool / SHighSchool
     * @throws BusinessException 学段取值非法
     */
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

    /**
     * 取某学科在某任务上的专项提示词片段（来自 subject-rules.json），供拼接模型系统提示。
     *
     * @param task 任务键，如 recognition 等，需与规则文件中的字段名一致
     * @return 以「【学科专项要求】」开头、以换行结尾的片段；学科无法识别时返回空串（不抛异常）
     */
    public static String prompt(String subject, String task) {
        var key = discipline(subject);
        if (key.isEmpty()) return "";
        var rule = RULES.path(key);
        return "【" + rule.path("name").asText() + "专项要求】" + rule.path(task).asText() + "\n";
    }
}
