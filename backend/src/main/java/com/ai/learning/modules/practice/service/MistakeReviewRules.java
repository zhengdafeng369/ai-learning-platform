package com.ai.learning.modules.practice.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 错题集复习状态机规则：双级修正判定、状态迁移与周排期，不依赖数据库与 Spring，便于单测。
 * <p>
 * 状态口径：pending（待巩固）→ reviewing（复习中）→ fixed（已修正）→ dormant（休眠），
 * 任意阶段答错都回到 reviewing 并累计复发次数。判定「已修正」为双级：题目级要求同一道错题
 * 在不同日期独立答对 2 次，知识点级要求该知识点在首次答错后的新作答里连续正确 3 次，
 * 两级同时满足才置 fixed，避免一次抄答案或一次同类题命中就误判已掌握。
 */
public final class MistakeReviewRules {
    private MistakeReviewRules() {
    }

    /** 排期与统计统一按上海时区计算自然日、ISO 周与自然月。 */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    public static final String PENDING = "pending";
    public static final String REVIEWING = "reviewing";
    public static final String FIXED = "fixed";
    public static final String DORMANT = "dormant";

    public static final String W1_MORNING = "w1_morning";
    public static final String W1_NOON = "w1_noon";
    public static final String W1_EVENING = "w1_evening";
    public static final String W2 = "w2";
    public static final String W3 = "w3";
    public static final String W4 = "w4";
    public static final String MONTHLY = "monthly";

    public static final String SELF_TEST = "self_test";
    public static final String VARIANT = "variant";
    public static final String ACCEPTANCE = "acceptance";
    public static final String MONTHLY_RECAP = "monthly_recap";

    public static final String SMOOTH = "smooth";
    public static final String STUCK = "stuck";
    public static final String WRONG = "wrong";

    /** 题目级门槛：同一道错题在不同日期独立答对 2 次。 */
    public static final int QUESTION_CORRECT_DAYS = 2;
    /** 知识点级门槛：首次答错后连续正确 3 次。 */
    public static final int POINT_CORRECT_STREAK = 3;
    /** W4 验收固定落在该 ISO 周的周五，留出周末复盘的余地。 */
    public static final DayOfWeek W4_ACCEPTANCE_DAY = DayOfWeek.FRIDAY;

    private static final Set<String> STATES = Set.of(PENDING, REVIEWING, FIXED, DORMANT);
    private static final Set<String> STAGES = Set.of(W1_MORNING, W1_NOON, W1_EVENING, W2, W3, W4, MONTHLY);
    private static final Set<String> ACTIONS = Set.of(SELF_TEST, VARIANT, ACCEPTANCE, MONTHLY_RECAP);
    private static final Set<String> RESULTS = Set.of(SMOOTH, STUCK, WRONG);

    /**
     * 校验错题复习状态是否属于固定枚举（pending/reviewing/fixed/dormant）。
     * <p>
     * 纯函数，无副作用；用于把外部传入的状态串归一化前的守门判断。
     *
     * @param state 待校验状态
     * @return true 表示合法；null 或未知取值返回 false
     */
    public static boolean knownState(String state) {
        return state != null && STATES.contains(state);
    }

    /**
     * 校验复习阶段是否属于固定枚举（W1 早/中/晚、W2、W3、W4、月末回归）。
     * <p>
     * 纯函数，无副作用。阶段决定排期，写入前必须经过本校验，避免自定义阶段破坏周计划。
     *
     * @param stage 待校验阶段
     * @return true 表示合法；null 或未知取值返回 false
     */
    public static boolean knownStage(String stage) {
        return stage != null && STAGES.contains(stage);
    }

    /**
     * 校验复习形式是否属于固定枚举（原题自测、同类变式、W4 验收、月末回归）。
     * <p>
     * 纯函数，无副作用。
     *
     * @param action 待校验复习形式
     * @return true 表示合法；null 或未知取值返回 false
     */
    public static boolean knownAction(String action) {
        return action != null && ACTIONS.contains(action);
    }

    /**
     * 校验本次复习结果是否属于固定枚举（顺利 / 卡住 / 答错）。
     * <p>
     * 纯函数，无副作用；结果与「是否答对」共同决定是否按复发处理。
     *
     * @param result 待校验结果
     * @return true 表示合法；null 或未知取值返回 false
     */
    public static boolean knownResult(String result) {
        return result != null && RESULTS.contains(result);
    }

    /** 该状态是否需要继续进周计划：已修正与休眠都不排周任务。 */
    public static boolean scheduled(String state) {
        return PENDING.equals(state) || REVIEWING.equals(state);
    }

    /** 修正判定的两级证据：题目级的不同日期答对天数、知识点级的连续正确次数。 */
    public record Evidence(int questionCorrectDays, int pointCorrectStreak) {
        public boolean questionFixed() {
            return questionCorrectDays >= QUESTION_CORRECT_DAYS;
        }

        public boolean pointFixed() {
            return pointCorrectStreak >= POINT_CORRECT_STREAK;
        }

        /** 双级都满足才算已修正。 */
        public boolean fixed() {
            return questionFixed() && pointFixed();
        }
    }

    /** 一次复习事件。corrected 表示本次是否答对，action 为复习形式，stage 为复习阶段。 */
    public record Event(String stage, String action, String result, boolean corrected) {
        /** 结果标为答错或标记未答对，都按复发处理。 */
        public boolean wrong() {
            return !corrected || WRONG.equals(result);
        }
    }

    /**
     * 状态迁移结果：新状态、是否记一次复发、是否本次进入 fixed/dormant（用于决定要不要写时间戳）、
     * 以及下一次应复习的阶段。
     */
    public record Transition(String state, boolean relapse, boolean fixedEntered, boolean dormantEntered,
                             String nextStage) {}

    /**
     * 迁移规则：
     * 1. 答错一律回 reviewing 并计一次复发，下一阶段回到 W2（次日重做）；
     * 2. 休眠状态的答对不再改状态，避免月末回归被普通复习事件提前唤醒；
     * 3. 已修正的错题在月末回归中答对，转入休眠；
     * 4. 其余答对事件按双级证据判定，满足即 fixed，不满足留在 reviewing。
     * 迁移只依赖入参，重复提交同一事件得到同一结果，fixed_at/dormant_at 由调用方只在新进入时写入。
     */
    public static Transition apply(String currentState, Event event, Evidence evidence) {
        String state = knownState(currentState) ? currentState : PENDING;
        if (event == null) {
            return new Transition(state, false, false, false, nextStage(state, null));
        }
        if (event.wrong()) {
            return new Transition(REVIEWING, true, false, false, W2);
        }
        if (DORMANT.equals(state)) {
            return new Transition(DORMANT, false, false, false, null);
        }
        if (FIXED.equals(state) && MONTHLY_RECAP.equals(event.action())) {
            return new Transition(DORMANT, false, false, true, null);
        }
        if (evidence != null && evidence.fixed()) {
            return new Transition(FIXED, false, !FIXED.equals(state), false, MONTHLY);
        }
        return new Transition(REVIEWING, false, false, false, nextStage(state, event.stage()));
    }

    /** 按状态与本次阶段给出下一次复习阶段；休眠不再排期。 */
    public static String nextStage(String state, String stage) {
        if (DORMANT.equals(state)) {
            return null;
        }
        if (FIXED.equals(state)) {
            return MONTHLY;
        }
        return switch (stage == null ? "" : stage) {
            case W1_MORNING -> W1_NOON;
            case W1_NOON -> W1_EVENING;
            case W1_EVENING -> W2;
            case W2 -> W3;
            case W3 -> W4;
            default -> MONTHLY;
        };
    }

    /** 从尾部倒着数连续正确次数，中间出现一次错误即中断。 */
    public static int trailingCorrect(List<Boolean> flags) {
        if (flags == null) {
            return 0;
        }
        int streak = 0;
        for (int index = flags.size() - 1; index >= 0; index--) {
            if (!Boolean.TRUE.equals(flags.get(index))) {
                break;
            }
            streak++;
        }
        return streak;
    }

    /** 周计划中的一次复习：日期、阶段与复习形式。 */
    public record Slot(LocalDate date, String stage, String action) {}

    /** ISO 周区间，end 为下周一（不含）。 */
    public record WeekRange(LocalDate start, LocalDate endExclusive) {}

    /** 自然月区间，end 为下月一号（不含）。 */
    public record MonthRange(String month, LocalDate start, LocalDate endExclusive) {}

    /** 把任意日期折算到所在 ISO 周的周一。 */
    public static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** 周参数缺省时取“今天”所在周。 */
    public static WeekRange weekRange(LocalDate week) {
        LocalDate monday = monday(week == null ? LocalDate.now(ZONE) : week);
        return new WeekRange(monday, monday.plusDays(7));
    }

    /**
     * 以首次答错日为锚点，返回该 ISO 周应复习的日期与阶段：
     * W1 收集当天早、中、晚各一次原题自测；W2 每天一次同类题；W3 周一与周三；W4 周五验收。
     * 超过 W4 仍未修正的错题按 W4 验收节奏继续安排，避免逾期错题从周计划里消失。
     */
    public static List<Slot> weeklySlots(LocalDate anchor, LocalDate weekStart) {
        if (anchor == null || weekStart == null) {
            return List.of();
        }
        LocalDate firstWeek = monday(anchor);
        LocalDate requested = monday(weekStart);
        if (requested.isBefore(firstWeek)) {
            return List.of();
        }
        int phase = (int) Math.min(ChronoUnit.WEEKS.between(firstWeek, requested), 3);
        return switch (phase) {
            case 0 -> List.of(new Slot(anchor, W1_MORNING, SELF_TEST),
                    new Slot(anchor, W1_NOON, SELF_TEST),
                    new Slot(anchor, W1_EVENING, SELF_TEST));
            case 1 -> {
                var slots = new ArrayList<Slot>(7);
                for (int day = 0; day < 7; day++) {
                    slots.add(new Slot(requested.plusDays(day), W2, VARIANT));
                }
                yield List.copyOf(slots);
            }
            case 2 -> List.of(new Slot(requested.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)), W3, VARIANT),
                    new Slot(requested.with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY)), W3, VARIANT));
            default -> List.of(new Slot(requested.with(TemporalAdjusters.nextOrSame(W4_ACCEPTANCE_DAY)),
                    W4, ACCEPTANCE));
        };
    }

    /** 该 ISO 周内是否包含月末最后一天；包含则返回该日期，用于追加月末回归。 */
    public static LocalDate monthEndInWeek(LocalDate weekStart) {
        if (weekStart == null) {
            return null;
        }
        LocalDate monday = monday(weekStart);
        LocalDate sunday = monday.plusDays(6);
        LocalDate end = YearMonth.from(monday).atEndOfMonth();
        if (end.isBefore(monday) || end.isAfter(sunday)) {
            end = YearMonth.from(sunday).atEndOfMonth();
        }
        return end.isBefore(monday) || end.isAfter(sunday) ? null : end;
    }

    /** 校验并解析 YYYY-MM；缺省返回当前自然月。 */
    public static boolean validMonth(String month) {
        if (month == null || month.isBlank()) {
            return true;
        }
        try {
            YearMonth.parse(month.strip());
            return true;
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    /**
     * 把 {@code YYYY-MM} 解析为自然月区间（上海时区口径，左闭右开：月首到下月一号）。
     * <p>
     * 纯函数，无副作用，不校验合法性（合法性请先用 {@link #validMonth}）。
     *
     * @param month 月份字符串，null 或空白时取当前自然月
     * @return 规范化后的月份字符串与区间起止日
     * @throws DateTimeParseException 格式不是 YYYY-MM 时抛出
     */
    public static MonthRange monthRange(String month) {
        YearMonth parsed = month == null || month.isBlank() ? YearMonth.now(ZONE) : YearMonth.parse(month.strip());
        return new MonthRange(parsed.toString(), parsed.atDay(1), parsed.plusMonths(1).atDay(1));
    }
}
