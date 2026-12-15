package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.service.MistakeReviewRules.Evidence;
import com.ai.learning.modules.practice.service.MistakeReviewRules.Event;
import com.ai.learning.modules.practice.service.MistakeReviewRules.Slot;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 错题复习规则的判定边界：双级修正、状态迁移与复发回退、W1-W4 阶段排期、月末回归触发日。
 */
class MistakeReviewRulesTest {

    private static final LocalDate ANCHOR = LocalDate.of(2026, 12, 15);

    @Test
    void questionLevelNeedsTwoDifferentDays() {
        assertFalse(new Evidence(1, 99).questionFixed(), "只有一天答对不能算题目级修正");
        assertTrue(new Evidence(2, 0).questionFixed());
        assertTrue(new Evidence(5, 0).questionFixed());
    }

    @Test
    void pointLevelNeedsThreeConsecutiveCorrect() {
        assertFalse(new Evidence(9, 2).pointFixed(), "连续正确 2 次不到知识点级门槛");
        assertTrue(new Evidence(0, 3).pointFixed());
    }

    @Test
    void fixedNeedsBothLevels() {
        assertFalse(new Evidence(1, 3).fixed(), "题目级不足时不能置已修正");
        assertFalse(new Evidence(2, 2).fixed(), "知识点级不足时不能置已修正");
        assertTrue(new Evidence(2, 3).fixed());
    }

    @Test
    void trailingCorrectStopsAtFirstWrong() {
        assertEquals(3, MistakeReviewRules.trailingCorrect(List.of(true, false, true, true, true)));
        assertEquals(0, MistakeReviewRules.trailingCorrect(List.of(true, false)));
        assertEquals(2, MistakeReviewRules.trailingCorrect(List.of(true, true)));
        assertEquals(0, MistakeReviewRules.trailingCorrect(List.of()));
        assertEquals(0, MistakeReviewRules.trailingCorrect(null));
    }

    @Test
    void wrongAnswerFallsBackToReviewingAndCountsRelapse() {
        var wrong = new Event(MistakeReviewRules.W2, MistakeReviewRules.VARIANT, MistakeReviewRules.WRONG, false);
        for (String state : List.of(MistakeReviewRules.PENDING, MistakeReviewRules.REVIEWING,
                MistakeReviewRules.FIXED, MistakeReviewRules.DORMANT)) {
            var transition = MistakeReviewRules.apply(state, wrong, new Evidence(9, 9));
            assertEquals(MistakeReviewRules.REVIEWING, transition.state(), state + " 答错必须回复习中");
            assertTrue(transition.relapse(), "答错要累计复发次数");
            assertEquals(MistakeReviewRules.W2, transition.nextStage(), "答错后次日重做");
        }
        // 结果标为答错时，即使前端误传 corrected=true 也按复发处理。
        var inconsistent = new Event(MistakeReviewRules.W4, MistakeReviewRules.ACCEPTANCE,
                MistakeReviewRules.WRONG, true);
        assertTrue(MistakeReviewRules.apply(MistakeReviewRules.FIXED, inconsistent, new Evidence(9, 9)).relapse());
    }

    @Test
    void correctAnswerPromotesOnlyOnDualEvidence() {
        var correct = new Event(MistakeReviewRules.W2, MistakeReviewRules.VARIANT, MistakeReviewRules.SMOOTH, true);
        var notFixed = MistakeReviewRules.apply(MistakeReviewRules.PENDING, correct, new Evidence(1, 3));
        assertEquals(MistakeReviewRules.REVIEWING, notFixed.state());
        assertFalse(notFixed.fixedEntered());

        var fixed = MistakeReviewRules.apply(MistakeReviewRules.REVIEWING, correct, new Evidence(2, 3));
        assertEquals(MistakeReviewRules.FIXED, fixed.state());
        assertTrue(fixed.fixedEntered(), "首次进入已修正才写 fixed_at");
        assertEquals(MistakeReviewRules.MONTHLY, fixed.nextStage());

        // 重复提交同一事件：状态与时间戳入口保持不变，保证幂等。
        var repeated = MistakeReviewRules.apply(MistakeReviewRules.FIXED, correct, new Evidence(2, 3));
        assertEquals(MistakeReviewRules.FIXED, repeated.state());
        assertFalse(repeated.fixedEntered(), "已修正的错题不应反复改写 fixed_at");
        assertFalse(repeated.relapse());
    }

    @Test
    void monthlyRecapSleepsFixedMistake() {
        var recap = new Event(MistakeReviewRules.MONTHLY, MistakeReviewRules.MONTHLY_RECAP,
                MistakeReviewRules.SMOOTH, true);
        var transition = MistakeReviewRules.apply(MistakeReviewRules.FIXED, recap, new Evidence(2, 3));
        assertEquals(MistakeReviewRules.DORMANT, transition.state());
        assertTrue(transition.dormantEntered());
        assertNull(transition.nextStage(), "休眠后不再排期");

        // 休眠状态被普通复习事件答对，不提前唤醒也不改状态。
        var normal = new Event(MistakeReviewRules.W2, MistakeReviewRules.VARIANT, MistakeReviewRules.SMOOTH, true);
        assertEquals(MistakeReviewRules.DORMANT,
                MistakeReviewRules.apply(MistakeReviewRules.DORMANT, normal, new Evidence(2, 3)).state());
    }

    @Test
    void nextStageFollowsWeekChain() {
        assertEquals(MistakeReviewRules.W1_NOON, MistakeReviewRules.nextStage(MistakeReviewRules.PENDING,
                MistakeReviewRules.W1_MORNING));
        assertEquals(MistakeReviewRules.W1_EVENING, MistakeReviewRules.nextStage(MistakeReviewRules.REVIEWING,
                MistakeReviewRules.W1_NOON));
        assertEquals(MistakeReviewRules.W2, MistakeReviewRules.nextStage(MistakeReviewRules.REVIEWING,
                MistakeReviewRules.W1_EVENING));
        assertEquals(MistakeReviewRules.W3, MistakeReviewRules.nextStage(MistakeReviewRules.REVIEWING,
                MistakeReviewRules.W2));
        assertEquals(MistakeReviewRules.W4, MistakeReviewRules.nextStage(MistakeReviewRules.REVIEWING,
                MistakeReviewRules.W3));
        assertEquals(MistakeReviewRules.MONTHLY, MistakeReviewRules.nextStage(MistakeReviewRules.REVIEWING,
                MistakeReviewRules.W4));
        assertEquals(MistakeReviewRules.MONTHLY, MistakeReviewRules.nextStage(MistakeReviewRules.FIXED, "any"));
        assertNull(MistakeReviewRules.nextStage(MistakeReviewRules.DORMANT, MistakeReviewRules.W2));
    }

    @Test
    void firstWeekSchedulesMorningNoonEvening() {
        var slots = MistakeReviewRules.weeklySlots(ANCHOR, ANCHOR);
        assertEquals(3, slots.size(), "W1 早、中、晚各一次");
        assertEquals(List.of(MistakeReviewRules.W1_MORNING, MistakeReviewRules.W1_NOON, MistakeReviewRules.W1_EVENING),
                slots.stream().map(Slot::stage).toList());
        assertTrue(slots.stream().allMatch(slot -> slot.date().equals(ANCHOR)), "W1 三次都在收集当天");
        assertTrue(slots.stream().allMatch(slot -> MistakeReviewRules.SELF_TEST.equals(slot.action())));
    }

    @Test
    void secondWeekSchedulesEveryDay() {
        var slots = MistakeReviewRules.weeklySlots(ANCHOR, LocalDate.of(2026, 12, 21));
        assertEquals(7, slots.size(), "W2 每天一次");
        assertEquals(LocalDate.of(2026, 12, 21), slots.get(0).date());
        assertEquals(LocalDate.of(2026, 12, 27), slots.get(6).date());
        assertTrue(slots.stream().allMatch(slot -> MistakeReviewRules.W2.equals(slot.stage())));
        assertTrue(slots.stream().allMatch(slot -> MistakeReviewRules.VARIANT.equals(slot.action())));
    }

    @Test
    void thirdWeekSchedulesMondayAndWednesday() {
        var slots = MistakeReviewRules.weeklySlots(ANCHOR, LocalDate.of(2026, 12, 30));
        assertEquals(2, slots.size(), "W3 只排周一与周三");
        assertEquals(LocalDate.of(2026, 12, 28), slots.get(0).date());
        assertEquals(LocalDate.of(2026, 12, 30), slots.get(1).date());
        assertTrue(slots.stream().allMatch(slot -> MistakeReviewRules.W3.equals(slot.stage())));
    }

    @Test
    void fourthWeekSchedulesAcceptanceOnFriday() {
        var slots = MistakeReviewRules.weeklySlots(ANCHOR, LocalDate.of(2027, 1, 6));
        assertEquals(1, slots.size(), "W4 只有一次验收");
        assertEquals(LocalDate.of(2027, 1, 8), slots.get(0).date());
        assertEquals(MistakeReviewRules.W4, slots.get(0).stage());
        assertEquals(MistakeReviewRules.ACCEPTANCE, slots.get(0).action());

        // 超过 W4 的逾期错题按验收节奏继续排，避免从计划里消失。
        var overdue = MistakeReviewRules.weeklySlots(ANCHOR, LocalDate.of(2027, 1, 13));
        assertEquals(1, overdue.size());
        assertEquals(MistakeReviewRules.W4, overdue.get(0).stage());
    }

    @Test
    void weekBeforeCollectionHasNoSlot() {
        assertTrue(MistakeReviewRules.weeklySlots(ANCHOR, LocalDate.of(2026, 12, 7)).isEmpty());
    }

    @Test
    void monthEndInWeekTriggersMonthlyRecap() {
        assertEquals(LocalDate.of(2026, 12, 31), MistakeReviewRules.monthEndInWeek(LocalDate.of(2026, 12, 28)));
        assertEquals(LocalDate.of(2027, 2, 28), MistakeReviewRules.monthEndInWeek(LocalDate.of(2027, 2, 22)));
        assertNull(MistakeReviewRules.monthEndInWeek(LocalDate.of(2026, 12, 14)), "普通周没有月末回归");
    }

    @Test
    void weekRangeUsesIsoMonday() {
        var range = MistakeReviewRules.weekRange(LocalDate.of(2026, 12, 17));
        assertEquals(LocalDate.of(2026, 12, 14), range.start(), "周四归到本周一");
        assertEquals(LocalDate.of(2026, 12, 21), range.endExclusive());
    }

    @Test
    void monthRangeCoversWholeNaturalMonth() {
        var range = MistakeReviewRules.monthRange("2026-12");
        assertEquals("2026-12", range.month());
        assertEquals(LocalDate.of(2026, 12, 1), range.start());
        assertEquals(LocalDate.of(2027, 1, 1), range.endExclusive());
        assertFalse(MistakeReviewRules.validMonth("2026-13"));
        assertTrue(MistakeReviewRules.validMonth(""));
    }

    @Test
    void enumValidationRejectsUnknownValues() {
        assertTrue(MistakeReviewRules.knownState(MistakeReviewRules.PENDING));
        assertFalse(MistakeReviewRules.knownState("done"));
        assertTrue(MistakeReviewRules.knownStage(MistakeReviewRules.W1_MORNING));
        assertFalse(MistakeReviewRules.knownStage("w5"));
        assertTrue(MistakeReviewRules.knownAction(MistakeReviewRules.MONTHLY_RECAP));
        assertFalse(MistakeReviewRules.knownAction("review"));
        assertTrue(MistakeReviewRules.knownResult(MistakeReviewRules.STUCK));
        assertFalse(MistakeReviewRules.knownResult("ok"));
    }
}
