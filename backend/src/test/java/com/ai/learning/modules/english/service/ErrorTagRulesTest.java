package com.ai.learning.modules.english.service;

import com.ai.learning.modules.english.service.ErrorTagRules.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 规则归因的边界：空输入不报错、优先级按证据强度排序、知识点名词不串类别。
 */
class ErrorTagRulesTest {

    @Test
    void emptyReasonIsUnknown() {
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify(null));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify(""));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("   "));
    }

    @Test
    void unmappedTextIsUnknown() {
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("【步骤缺失】长难句主干分析相关步骤出现偏差。"));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("未作答"));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("整卷题干和作答识别不足，无法判断对错"));
    }

    @Test
    void eachCategoryMatchesItsOwnKeywords() {
        assertEquals(Tag.SPELLING, ErrorTagRules.classify("拼写错误，应为 definitely"));
        assertEquals(Tag.MORPHOLOGY, ErrorTagRules.classify("时态用错，需过去式"));
        assertEquals(Tag.COLLOCATION, ErrorTagRules.classify("固定搭配错误，应为 arrive at"));
        assertEquals(Tag.POS, ErrorTagRules.classify("词性误用，把 success 当形容词"));
        assertEquals(Tag.SEMANTICS, ErrorTagRules.classify("词义理解偏差，用词不当"));
    }

    /** 优先级：拼写 > 形态 > 搭配 > 词性 > 语义，同时命中多个时取证据更强的一类。 */
    @Test
    void priorityFollowsRuleOrder() {
        assertEquals(Tag.SPELLING, ErrorTagRules.classify("拼写错误，时态也没写对"));
        assertEquals(Tag.MORPHOLOGY, ErrorTagRules.classify("单复数与介词搭配都有问题"));
        assertEquals(Tag.COLLOCATION, ErrorTagRules.classify("介词搭配错，词性也看错了"));
        assertEquals(Tag.POS, ErrorTagRules.classify("词性用错，词义也选偏了"));
    }

    /** 知识点名「名词性从句」含「词性」，必须先屏蔽，不能被判成词性误用。 */
    @Test
    void knowledgePointNameIsNotTreatedAsPos() {
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("【概念不清】名词性从句相关步骤出现偏差。"));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify("【步骤缺失】名词性从句相关步骤出现偏差。"));
    }

    @Test
    void longTextIsTruncatedButStillClassified() {
        String padding = "无关描述。".repeat(2_000);
        assertEquals(Tag.SPELLING, ErrorTagRules.classify("拼写错误" + padding));
        assertEquals(Tag.UNKNOWN, ErrorTagRules.classify(padding + "拼写错误"));
    }

    @Test
    void englishKeywordsAreCaseInsensitive() {
        assertEquals(Tag.SPELLING, ErrorTagRules.classify("Spelling mistake"));
        assertEquals(Tag.MORPHOLOGY, ErrorTagRules.classify("TENSE error, use past form"));
        assertEquals(Tag.COLLOCATION, ErrorTagRules.classify("Preposition misuse"));
    }
}
