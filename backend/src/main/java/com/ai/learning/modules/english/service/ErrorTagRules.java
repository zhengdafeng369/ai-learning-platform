package com.ai.learning.modules.english.service;

import java.util.List;
import java.util.Locale;

/**
 * 英语错因文本到六类错误枚举的纯规则映射：不调模型、不写库、无状态。
 * <p>
 * 只做保守匹配：命中明确措辞才归类，其余一律 unknown，宁可少归也不瞎猜。
 * 规则表有序，{@code List.of} 的排列顺序即优先级，命中即停：
 * 拼写 &gt; 形态 &gt; 搭配 &gt; 词性 &gt; 语义。
 * 这样排的理由是证据强度递减：拼写与形态通常有明确的字面线索（拼错、时态、单复数），
 * 搭配与词性需要看上下文里的词与句子成分，语义类（词义、意思、选错）最容易与
 * 其它原因混在一起，所以压到最后，避免它抢走更明确类别的证据。
 */
public final class ErrorTagRules {

    /** 六类枚举，与设计文档的码值一致。 */
    public enum Tag {
        SPELLING("spelling"),
        MORPHOLOGY("morphology"),
        COLLOCATION("collocation"),
        POS("pos"),
        SEMANTICS("semantics"),
        UNKNOWN("unknown");

        private final String code;

        Tag(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /**
     * 规则只看前 4000 个字符：批改文本最长 200 字，超长文本多为异常拼接，
     * 截断后仍能覆盖真实措辞，同时避免拿一段噪声文本做全量扫描。
     */
    private static final int MAX_LENGTH = 4_000;

    /**
     * 语法点名词里含有分类关键词，先屏蔽再匹配，避免把知识点名当成错因措辞。
     * 例：「名词性从句」含「词性」，不屏蔽会被误判为词性误用。
     */
    private static final List<String> GUARDS = List.of("名词性", "形容词性", "副词性");

    /** 一条规则=一个类别+一组关键词，组内任一命中即算命中该类。 */
    private record Rule(Tag tag, List<String> keywords) {}

    /**
     * 有序规则表，顺序即优先级。关键词分两级：
     * 一级是错因文本里的直接措辞；二级是批改流水线写进 error_reason 的知识点名
     * （如「非谓语动词」「虚拟语气」「上下文猜词」），这类文本把错因描述成
     * 「某知识点相关步骤出现偏差」，只能按知识点所属的语言维度归类，
     * 粒度是题目层面而非错误层面，因此只保留指代最明确的几个词。
     * 中英文都覆盖，且统一转小写后匹配，英文不区分大小写。
     */
    private static final List<Rule> RULES = List.of(
            new Rule(Tag.SPELLING, List.of("拼写", "拼错", "拼写错误", "spelling", "misspell")),
            new Rule(Tag.MORPHOLOGY, List.of("单复数", "复数", "时态", "过去式", "现在完成", "比较级", "最高级",
                    "词形", "动词形式", "动词基本形式", "非谓语动词", "虚拟语气", "语态",
                    "tense", "plural", "verb form", "morpholog")),
            new Rule(Tag.COLLOCATION, List.of("介词", "搭配", "固定搭配", "短语",
                    "preposition", "collocation", "phrase")),
            new Rule(Tag.POS, List.of("词性", "名词作", "形容词", "副词", "part of speech")),
            new Rule(Tag.SEMANTICS, List.of("词义", "意思", "理解为", "翻译不当", "选错", "用词不当",
                    "上下文猜词", "猜词", "semantic"))
    );

    private ErrorTagRules() {
    }

    /**
     * 把 error_reason 归到六类之一。null、空串、全空白与超长文本都安全返回 unknown。
     */
    public static Tag classify(String reason) {
        String text = normalize(reason);
        if (text.isEmpty()) return Tag.UNKNOWN;
        for (Rule rule : RULES) {
            for (String keyword : rule.keywords()) {
                if (text.contains(keyword)) return rule.tag();
            }
        }
        return Tag.UNKNOWN;
    }

    /** 归一化：判空、去首尾空白、转小写、截断，并屏蔽知识点名词。 */
    private static String normalize(String reason) {
        if (reason == null) return "";
        String text = reason.strip();
        if (text.isEmpty()) return "";
        if (text.length() > MAX_LENGTH) text = text.substring(0, MAX_LENGTH);
        text = text.toLowerCase(Locale.ROOT);
        for (String guard : GUARDS) {
            text = text.replace(guard, "_");
        }
        return text;
    }
}
