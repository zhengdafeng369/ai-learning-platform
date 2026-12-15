package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.service.LevelProfileRules.LevelStat;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分层规则的判定边界：样本不足不下结论、三档入口互斥、学科覆盖只改判定线不改样本门槛。
 */
class LevelProfileRulesTest {

    private static LevelProfileSettings settings(String subjects, String overrides) {
        var settings = new LevelProfileSettings();
        settings.minValid = 8;
        settings.minLevelSamples = 3;
        settings.highConfidenceSample = 30;
        settings.weakRateBelow = 70;
        settings.advancedRateAtLeast = 90;
        settings.stabilityWindow = 5;
        settings.stabilityMin = 3;
        settings.subjects = subjects;
        settings.overrides = overrides;
        return settings;
    }

    private static Map<Integer, LevelStat> levels(int easy, int middle, int hard) {
        return Map.of(1, new LevelStat(5, easy), 2, new LevelStat(5, middle), 3, new LevelStat(5, hard));
    }

    @Test
    void blankSubjectListFallsBackToEmpty() {
        assertTrue(LevelProfileRules.subjects(settings("", "")).isEmpty());
        assertEquals(List.of("SHighSchool_Math", "SHighSchool_English"),
                LevelProfileRules.subjects(settings(" SHighSchool_Math , SHighSchool_English ,SHighSchool_Math", "")));
    }

    @Test
    void sampleShortageNeverConcludes() {
        var rules = LevelProfileRules.resolve(settings("SHighSchool_Math", ""), "SHighSchool_Math");
        assertEquals("unknown", LevelProfileRules.level(rules, 7, levels(20, 95, 95)));
        assertEquals("unknown",
                LevelProfileRules.level(rules, 30, Map.of(1, new LevelStat(5, 20), 2, new LevelStat(2, 95))));
        assertEquals("low", LevelProfileRules.confidence(rules, 7, levels(20, 95, 95)));
    }

    @Test
    void threeLevelsAreExclusive() {
        var rules = LevelProfileRules.resolve(settings("SHighSchool_Math", ""), "SHighSchool_Math");
        assertEquals("weak", LevelProfileRules.level(rules, 30, levels(69, 95, 95)));
        assertEquals("middle", LevelProfileRules.level(rules, 30, levels(70, 89, 95)));
        assertEquals("advanced", LevelProfileRules.level(rules, 30, levels(90, 90, 95)));
        assertEquals("high", LevelProfileRules.confidence(rules, 30, levels(70, 89, 95)));
        assertEquals("medium", LevelProfileRules.confidence(rules, 29, levels(70, 89, 95)));
    }

    @Test
    void overrideChangesLineOnlyForConfiguredSubject() {
        var configured = settings("SHighSchool_Chinese,SHighSchool_Math", "SHighSchool_Chinese=78/93");
        var chinese = LevelProfileRules.resolve(configured, "SHighSchool_Chinese");
        assertEquals(78, chinese.weakRateBelow());
        assertEquals(93, chinese.advancedRateAtLeast());
        assertEquals("weak", LevelProfileRules.level(chinese, 30, levels(75, 93, 95)));
        var math = LevelProfileRules.resolve(configured, "SHighSchool_Math");
        assertEquals(70, math.weakRateBelow());
        assertEquals(90, math.advancedRateAtLeast());
        // 数学用默认线（弱 <70、强 ≥90）：中档 91 已过进阶线，判 advanced；语文用覆盖线（78/93）判 middle。
        assertEquals("advanced", LevelProfileRules.level(math, 30, levels(75, 91, 95)));
        assertEquals("middle", LevelProfileRules.level(chinese, 30, levels(80, 92, 95)));
    }

    @Test
    void malformedOverridesFallBackToDefaults() {
        var configured = settings("SHighSchool_Math", "SHighSchool_Math=abc/90,bad,SHighSchool_Math=0/90,SHighSchool_Math=70/120");
        var rules = LevelProfileRules.resolve(configured, "SHighSchool_Math");
        assertEquals(70, rules.weakRateBelow());
        assertEquals(90, rules.advancedRateAtLeast());
        assertTrue(LevelProfileRules.overrides(settings("", "SHighSchool_Math=65/88")).containsKey("SHighSchool_Math"));
        assertFalse(LevelProfileRules.overrides(settings("", "没有等号")).containsKey("没有等号"));
    }

    @Test
    void rateIgnoresEmptyDenominator() {
        assertEquals(0, LevelProfileRules.rate(0, 0));
        assertEquals(67, LevelProfileRules.rate(2, 3));
    }
}
