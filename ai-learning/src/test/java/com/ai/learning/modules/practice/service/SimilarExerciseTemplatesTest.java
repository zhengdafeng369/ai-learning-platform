package com.ai.learning.modules.practice.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SimilarExerciseTemplatesTest {
    @Test
    void compositeSlotsRequireOneTemplateToCoverEveryPoint() {
        var combined = new AssemblyPreview.Slot(1, "解答题", "进阶", "从有序数据求中位数",
                java.util.List.of("用方差比较稳定性"));
        var exercise = AssemblyPreview.fallback(combined, "无参考题。", java.util.Set.of(), 0).exercise();
        assertNotNull(exercise);
        assertTrue(exercise.stem().contains("中位数"));
        assertTrue(exercise.stem().contains("方差"));
        var incompatible = new AssemblyPreview.Slot(1, "解答题", "进阶", combined.point(),
                java.util.List.of("内角和定理与缺角计算"));
        assertNull(AssemblyPreview.fallback(incompatible, "无参考题。", java.util.Set.of(), 0).exercise());
    }

    @Test
    void fallbackKeepsSlotConstraintsAndSkipsUsedStems() {
        var slot = new AssemblyPreview.Slot(1, "选择题", "基础", "内角和定理与缺角计算");
        var generated = AssemblyPreview.fallback(slot, "没有原题。", java.util.Set.of(), 0);
        assertNull(generated.source());
        assertNotNull(generated.exercise());
        assertEquals(4, new java.util.HashSet<>(generated.exercise().choices()).size());
        var next = AssemblyPreview.fallback(slot, "没有原题。",
                java.util.Set.of(generated.exercise().stem()), 1);
        assertNotEquals(generated.exercise().stem(), next.exercise().stem());
        var hard = new AssemblyPreview.Slot(1, "选择题", "拓展", slot.point());
        var missing = AssemblyPreview.fallback(hard, "没有原题。", java.util.Set.of(), 0);
        assertNull(missing.exercise());
        assertTrue(missing.issue().contains("没有原题。"));
    }

    @Test
    void generatesStatisticsWithVerifiableComparisons() {
        assertEquals("STATISTICS_COMPARISON", SimilarExercises.supportedKind("请说明理由",
                java.util.List.of("中位数", "众数", "方差比较", "统计决策")));
        var exercise = SimilarExerciseTemplates.build("STATISTICS_COMPARISON", 2, 1, 1, 1);
        assertTrue(exercise.answer().contains("4.5，众数为 4"));
        assertTrue(exercise.explanation().contains("甲的方差为 2.8，乙的方差为 4.4"));
        assertTrue(exercise.stem().contains("甲：3，4，4，4，4，5，5，5，7，9"));
    }

    @Test
    void calculatesAnswersAndRejectsInvalidFigures() {
        assertEquals("14", SimilarExerciseTemplates.build("ARITHMETIC", 4, 3, 5, 5).answer());
        assertEquals("3", SimilarExerciseTemplates.build("LINEAR", 2, 4, 3, 1).answer());
        assertEquals("3/4", SimilarExerciseTemplates.build("FRACTION", 1, 2, 1, 4).answer());
        assertEquals("5", SimilarExerciseTemplates.build("RIGHT_TRIANGLE", 3, 4, 1, 1).answer());
        assertEquals("7/2", SimilarExerciseTemplates.build("MIDSEGMENT", 7, 1, 1, 1).answer());
        assertEquals("14", SimilarExerciseTemplates.build("CIRCLE", 7, 1, 1, 1).answer());
        assertThrows(IllegalArgumentException.class, () -> SimilarExerciseTemplates.build("RIGHT_TRIANGLE", 3, 3, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SimilarExerciseTemplates.build("CIRCLE", 0, 1, 1, 1));
    }

    @Test
    void keepsKnowledgeFromGradingAndRejectsUnmatchedCompositeQuestions() {
        var topics = java.util.List.of("矩形对角线交点坐标", "图形平移与坐标变化");
        assertEquals("RECTANGLE_TRANSLATION", SimilarExercises.supportedKind("矩形向左平移", topics));
        var shape = SimilarExerciseTemplates.build("RECTANGLE_TRANSLATION", 3, 4, 1, 1);
        assertEquals("(-3,4)", shape.answer());
        assertTrue(SimilarExerciseTemplates.matches("（−3，4）", shape.answer()));
        assertEquals("ZERO_POWER", SimilarExercises.supportedKind("计算和解不等式组", java.util.List.of("零指数幂")));
        assertThrows(com.ai.learning.framework.exception.BusinessException.class,
                () -> SimilarExercises.supportedKind("直角三角形求斜边", java.util.List.of("轴对称性质","勾股定理")));
    }

    @Test
    void preservesChoiceFormatAndBuildsDistinctDistractors() {
        assertTrue(SimilarExercises.singleChoice((byte) 5,
                "原题 $$A . -3$$ $$B . -2$$ $$C . 2$$ $$D . 5$$"));
        assertTrue(SimilarExercises.singleChoice((byte) 1, "矩形向左平移"));
        assertFalse(SimilarExercises.singleChoice((byte) 4, "计算 (3-π)°"));

        var temperature = SimilarExerciseTemplates.build("SIGNED_SUM", 7, 9, 1, 1, true);
        assertEquals(java.util.Set.of("2", "-16", "16", "-2"), new java.util.HashSet<>(temperature.choices()));
        var rectangle = SimilarExerciseTemplates.build("RECTANGLE_TRANSLATION", 4, 4, 1, 1, true);
        assertEquals(java.util.Set.of("(-4,4)", "(4,4)", "(-8,4)", "(-4,0)"),
                new java.util.HashSet<>(rectangle.choices()));
        assertTrue(SimilarExerciseTemplates.build("ZERO_POWER", 5, 1, 1, 1, false).choices().isEmpty());
    }

    @Test
    void acceptsEquivalentRadicalsWithoutRounding() {
        assertTrue(SimilarExerciseTemplates.matches("sqrt(12)", "2√3"));
        assertTrue(SimilarExerciseTemplates.matches("根号3", "√3"));
        assertTrue(SimilarExerciseTemplates.matches("√4", "2"));
        assertFalse(SimilarExerciseTemplates.matches("−√4", "2"));
        assertFalse(SimilarExerciseTemplates.matches("√3", "1"));
    }

    @Test
    void comparesEquivalentNumbersExactly() {
        assertTrue(SimilarExerciseTemplates.matches("0.75", "3/4"));
        assertTrue(SimilarExerciseTemplates.matches("6／8", "3/4"));
        assertFalse(SimilarExerciseTemplates.matches("0.333333333333", "1/3"));
        assertThrows(IllegalArgumentException.class, () -> SimilarExerciseTemplates.matches("1/0", "0"));
    }
    @Test
    void validatesTextOptionsAndFillAnswersWithoutLosingNumericEquivalence() {
        assertFalse(SimilarExerciseTemplates.equivalentOptions("无法确定", "积为负数"));
        assertTrue(SimilarExerciseTemplates.equivalentOptions("积为正数", " 积为正数 "));
        assertTrue(SimilarExerciseTemplates.equivalentOptions("0.5", "1/2"));
        assertTrue(SimilarExerciseTemplates.matchesFillAnswer("正数", "正数"));
        assertFalse(SimilarExerciseTemplates.matchesFillAnswer("负数", "正数"));
        assertTrue(SimilarExerciseTemplates.matchesFillAnswer("0.5", "1/2"));
    }
}
