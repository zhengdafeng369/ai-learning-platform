package com.ai.learning.modules.practice.service;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ManualGradingReasonTest {
    @Test
    void tagsManualReasonAndMapsErrorType() {
        assertEquals("【计算错误】符号写反，计算错误", ManualGrading.taggedReason("符号写反，计算错误", "wrong"));
        assertEquals("【概念不清】概念没理解", ManualGrading.taggedReason("【概念不清】概念没理解", "wrong"));
        assertEquals("【未作答】", ManualGrading.taggedReason(null, "blank"));
        assertEquals("", ManualGrading.taggedReason(null, "correct"));

        assertEquals(2, ManualGrading.errorTypeOf("【计算错误】符号写反"));
        assertEquals(1, ManualGrading.errorTypeOf("【概念不清】概念没理解"));
        assertEquals(4, ManualGrading.errorTypeOf("【未作答】"));
        assertNull(ManualGrading.errorTypeOf("无标签的说明"));
    }

    @Test
    void keepsStructuredFieldsWhenKnowledgePointNameUnchanged() {
        var existing = new LinkedHashMap<String, Map<String, Object>>();
        existing.put("函数单调性", Map.<String, Object>of(
                "name", "函数单调性", "mastery_level", "未掌握", "outcome", "wrong",
                "application_complexity", 2, "subquestion", "（1）"));

        var merged = ManualGrading.mergePoints(existing, List.of("函数单调性", "新增知识点"));

        assertEquals(existing.get("函数单调性"), merged.get(0));
        assertEquals(Map.of("name", "新增知识点"), merged.get(1));
    }
}
