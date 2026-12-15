package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.service.MistakeReviewService.FinalItem;
import com.ai.learning.modules.practice.service.MistakeReviewService.PlanItem;
import com.ai.learning.modules.practice.service.MistakeReviewService.PlanSlot;
import com.ai.learning.modules.practice.service.MistakeReviewService.ReviewRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 错题复习服务的口径：无权限范围返回空结果、月度统计按自然月聚合、周计划排除已修正并追加月末回归、
 * 槽位完成标记按「错题 + 日期 + 阶段」批量取、同一天同阶段重复提交幂等、期末清单排序固定。
 * 用记录 SQL 的 JdbcTemplate 桩验证，不连数据库。
 */
class MistakeReviewServiceTest {

    /** 复习事件流水里的完成槽位：错题 ID、日期、阶段。 */
    private record DoneSlot(long mistakeId, LocalDate day, String stage) {}

    private static final class Stub extends JdbcTemplate {
        private final List<String> sqls = new ArrayList<>();
        private final List<Object[]> arguments = new ArrayList<>();
        private final List<String> updates = new ArrayList<>();
        private List<PlanItem> active = List.of();
        private List<PlanItem> monthly = List.of();
        private List<FinalItem> finalItems = List.of();
        private List<DoneSlot> done = List.of();
        private ResultSet stateRow;
        private int duplicated;
        private int affected = 1;

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
            sqls.add(sql);
            arguments.add(parameters);
            if (sql.contains("m.state IN ('pending','reviewing')")) {
                return (List<T>) active;
            }
            if (sql.contains("m.state = 'fixed'")) {
                return (List<T>) monthly;
            }
            if (sql.contains("m.relapse_count DESC")) {
                return (List<T>) finalItems;
            }
            if (sql.contains("FROM t_mistake_item WHERE id = ?")) {
                if (stateRow == null) {
                    return List.of();
                }
                try {
                    return (List<T>) List.of(mapper.mapRow(stateRow, 0));
                } catch (java.sql.SQLException error) {
                    throw new IllegalStateException(error);
                }
            }
            return List.of();
        }

        /** 周计划里取完成槽位用的是回调式查询，这里按预置数据回放。 */
        @Override
        public void query(String sql, org.springframework.jdbc.core.RowCallbackHandler handler, Object... parameters) {
            sqls.add(sql);
            arguments.add(parameters);
            if (!sql.contains("FROM t_mistake_review_log")) {
                return;
            }
            try {
                for (var slot : done) {
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getLong("mistake_id")).thenReturn(slot.mistakeId());
                    when(rs.getObject("answered_day", LocalDate.class)).thenReturn(slot.day());
                    when(rs.getString("stage")).thenReturn(slot.stage());
                    handler.processRow(rs);
                }
            } catch (java.sql.SQLException error) {
                throw new IllegalStateException(error);
            }
        }

        @Override
        public int update(String sql, Object... parameters) {
            updates.add(sql);
            return affected;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> type, Object... parameters) {
            sqls.add(sql);
            arguments.add(parameters);
            if (sql.contains("first_wrong_time >=")) {
                return type.cast(4);
            }
            if (sql.contains("fixed_at >=")) {
                return type.cast(2);
            }
            if (sql.contains("result = 'wrong'")) {
                return type.cast(3);
            }
            if (sql.contains("dormant_at >=")) {
                return type.cast(1);
            }
            if (sql.contains("DATE(answered_at) = ?")) {
                return type.cast(duplicated);
            }
            return type.cast(0);
        }
    }

    private static MistakeReviewService service(Stub db) {
        return new MistakeReviewService(db, new LearningHistory(db, new GradingFields(new ObjectMapper())),
                new PracticeAccess(db, null));
    }

    private static PlanItem planItem(long id, String state, LocalDateTime firstWrong) {
        return new PlanItem(id, "100" + id, "1", "JHighSchool_Math", "一元二次方程", state, firstWrong, List.of());
    }

    @Test
    void boardWithoutStudentAndTenantReturnsEmpty() {
        var db = new Stub();
        var board = service(db).board(null, null, false, 1, 10, null);

        assertEquals(0, board.total());
        assertTrue(board.records().isEmpty());
        assertTrue(db.sqls.isEmpty(), "无权限范围不应触达数据库");
    }

    @Test
    void statsAggregatesNaturalMonthWindows() {
        var db = new Stub();
        var stats = service(db).stats(19L, 7L, "2026-12");

        assertEquals("2026-12", stats.month());
        assertEquals(4, stats.total(), "当月新收集");
        assertEquals(2, stats.fixed(), "当月转已修正");
        assertEquals(3, stats.relapse(), "当月复发次数");
        assertEquals(1, stats.dormant(), "当月进入休眠");
        assertEquals(4, db.sqls.size(), "四个口径各查一次");
        assertTrue(db.sqls.stream().anyMatch(sql -> sql.contains("first_wrong_time >=")));
        assertTrue(db.sqls.stream().anyMatch(sql -> sql.contains("fixed_at >=")));
        assertTrue(db.sqls.stream().anyMatch(sql -> sql.contains("result = 'wrong'")));
        assertTrue(db.sqls.stream().anyMatch(sql -> sql.contains("dormant_at >=")));
        var bounds = List.of(LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2027, 1, 1, 0, 0));
        assertTrue(db.arguments.stream().allMatch(args -> Arrays.asList(args).containsAll(bounds)),
                "所有统计都按自然月边界过滤");
    }

    @Test
    void statsRejectsMalformedMonth() {
        assertThrows(BusinessException.class, () -> service(new Stub()).stats(19L, 7L, "2026-13"));
    }

    @Test
    void planSkipsFixedAndAppendsMonthlyRecap() {
        var db = new Stub();
        db.active = List.of(planItem(1, MistakeReviewRules.REVIEWING, LocalDateTime.of(2026, 12, 15, 14, 0)),
                planItem(2, MistakeReviewRules.FIXED, LocalDateTime.of(2026, 12, 15, 14, 0)));
        db.monthly = List.of(planItem(3, MistakeReviewRules.FIXED, LocalDateTime.of(2026, 11, 2, 9, 0)));

        // 2026-12-28 所在周包含 12 月最后一天，既排 W3 又追加月末回归。
        var plan = service(db).plan(19L, 7L, LocalDate.of(2026, 12, 30));

        assertEquals(LocalDate.of(2026, 12, 28), plan.weekStart());
        assertEquals(2, plan.records().size(), "已修正的错题不进周任务，只保留复习中与月末回归");
        var reviewing = plan.records().get(0);
        assertEquals(MistakeReviewRules.REVIEWING, reviewing.state());
        assertEquals(2, reviewing.slots().size(), "W3 排周一与周三");
        assertEquals(LocalDate.of(2026, 12, 28), reviewing.slots().get(0).date());
        assertEquals(LocalDate.of(2026, 12, 30), reviewing.slots().get(1).date());
        var recap = plan.records().get(1);
        assertEquals(MistakeReviewRules.MONTHLY, recap.slots().get(0).stage());
        assertEquals(LocalDate.of(2026, 12, 31), recap.slots().get(0).date());
        assertEquals(MistakeReviewRules.MONTHLY_RECAP, recap.slots().get(0).action());
    }

    @Test
    void finalReviewKeepsFixedOrderingAndLimit() {        var db = new Stub();
        db.finalItems = List.of(new FinalItem(5, "105", "2", "JHighSchool_Math", "一元二次方程",
                MistakeReviewRules.REVIEWING, 2, LocalDateTime.of(2026, 11, 3, 10, 0), null, null));

        var review = service(db).finalReview(19L, 7L, "2026-S1");

        assertEquals("2026-S1", review.term(), "term 原样回传，不做学期建模");
        assertEquals(1, review.total());
        String sql = db.sqls.get(0);
        assertTrue(sql.contains("CASE WHEN m.state IN ('fixed','dormant') THEN 1 ELSE 0 END"), "未修正优先");
        assertTrue(sql.contains("m.relapse_count DESC"), "复发次数降序");
        assertTrue(sql.contains("m.first_wrong_time ASC"), "首次答错时间升序");
        assertTrue(sql.contains("LIMIT 100"), "最多 100 条");
        assertFalse(review.records().isEmpty());
    }

    @Test
    void reviewRejectsInvalidStageBeforeTouchingDatabase() {
        var db = new Stub();
        var account = new PracticeAccess.Account(7L, 19L, "STUDENT");
        var error = assertThrows(BusinessException.class, () -> service(db).review(account,
                new ReviewRequest(1L, "w9", MistakeReviewRules.SELF_TEST, MistakeReviewRules.SMOOTH, true)));
        assertEquals("复习阶段无效", error.getMessage());
        assertTrue(db.sqls.isEmpty());
    }

    @Test
    void reviewRequiresCorrectedFlag() {
        var account = new PracticeAccess.Account(7L, 19L, "STUDENT");
        var error = assertThrows(BusinessException.class, () -> service(new Stub()).review(account,
                new ReviewRequest(1L, MistakeReviewRules.W1_MORNING, MistakeReviewRules.SELF_TEST,
                        MistakeReviewRules.SMOOTH, null)));
        assertEquals("请提交本次是否答对", error.getMessage());
    }

    /** 后台对账只增不删，改判后不再算错题的条目仍留在状态表里，排期与期末清单必须把它们排除。 */
    @Test
    void planAndFinalReviewSkipItemsNoLongerMistakes() {
        var db = new Stub();
        db.active = List.of(planItem(1, MistakeReviewRules.REVIEWING, LocalDateTime.of(2026, 12, 15, 14, 0)));

        service(db).plan(19L, 7L, LocalDate.of(2026, 12, 15));
        service(db).finalReview(19L, 7L, null);

        assertEquals(3, db.sqls.size(), "两条排期查询加一次槽位完成查询");
        var schedule = db.sqls.stream().filter(sql -> sql.contains("a.question_id = m.question_id")).toList();
        assertEquals(2, schedule.size());
        assertTrue(schedule.stream().allMatch(sql -> sql.contains("COALESCE(a.grade_status,'') <> 'blank'")),
                "周计划与期末清单都按当前判错口径过滤，并排除空卷");
    }

    /**
     * 槽位完成标记：同一天早/中/晚三条槽位各查各的，一条已提交不影响另外两条。
     * 完成键固定为「错题 + 日期 + 阶段」，且整周只查一次流水，不逐槽位查库。
     */
    @Test
    void planMarksEachSlotDoneIndependentlyWithOneQuery() {
        var db = new Stub();
        db.active = List.of(planItem(1, MistakeReviewRules.REVIEWING, LocalDateTime.of(2026, 12, 14, 9, 0)));
        db.done = List.of(new DoneSlot(1, LocalDate.of(2026, 12, 14), MistakeReviewRules.W1_MORNING));

        var plan = service(db).plan(19L, 7L, LocalDate.of(2026, 12, 14));

        var slots = plan.records().get(0).slots();
        assertEquals(3, slots.size(), "W1 收集当天排早、中、晚三条槽位");
        assertTrue(slots.get(0).done(), "只有早上那条提交过");
        assertFalse(slots.get(1).done(), "中午未提交");
        assertFalse(slots.get(2).done(), "晚上未提交");
        assertEquals(MistakeReviewRules.W1_MORNING, slots.get(0).stage());
        assertEquals(1, db.sqls.stream().filter(sql -> sql.contains("FROM t_mistake_review_log")).count(),
                "整周只查一次复习流水");
    }

    /** 槽位完成标记的 SQL 口径：按学生、日期区间与错题批量取，键由日期与阶段拼成。 */
    @Test
    void slotDoneQueryScopesByStudentDateRangeAndStage() {
        var db = new Stub();
        db.active = List.of(planItem(1, MistakeReviewRules.REVIEWING, LocalDateTime.of(2026, 12, 14, 9, 0)));

        service(db).plan(19L, 7L, LocalDate.of(2026, 12, 14));

        String sql = db.sqls.stream().filter(item -> item.contains("FROM t_mistake_review_log")).findFirst().orElseThrow();
        assertTrue(sql.contains("DATE(answered_at) AS answered_day"), "完成判定按自然日");
        assertTrue(sql.contains("stage"), "同一错题同一天按阶段区分");
        assertTrue(sql.contains("answered_at >= ? AND answered_at < ?"), "只取本周区间，索引可用");
        assertTrue(sql.contains("mistake_id IN (?)"), "按当周错题批量取");
        var args = db.arguments.get(db.sqls.indexOf(sql));
        assertEquals(7L, args[0], "限定当前学生");
        assertEquals(LocalDateTime.of(2026, 12, 14, 0, 0), args[1]);
        assertEquals(LocalDateTime.of(2026, 12, 21, 0, 0), args[2]);
        assertEquals(1L, args[3], "错题 ID 作为 IN 的参数");
    }

    /** 同一天同一阶段重复提交：不再写事件、不再推进状态，返回 repeated。 */
    @Test
    void reviewRepeatsSameDayAndStageWithoutWriting() {
        var db = new Stub();
        db.stateRow = stateRow(MistakeReviewRules.REVIEWING, 2);
        db.duplicated = 1;
        var account = new PracticeAccess.Account(7L, 19L, "STUDENT");

        var result = service(db).review(account, new ReviewRequest(1L, MistakeReviewRules.W1_MORNING,
                MistakeReviewRules.SELF_TEST, MistakeReviewRules.SMOOTH, true));

        assertTrue(result.repeated(), "同一天同一阶段重复提交标记为重复");
        assertTrue(db.updates.isEmpty(), "不重复写事件、不重复推进状态");
        assertEquals(MistakeReviewRules.REVIEWING, result.state());
        assertEquals(2, result.relapseCount(), "复发次数保持原值");
        String sql = db.sqls.stream().filter(item -> item.contains("FROM t_mistake_review_log")).findFirst().orElseThrow();
        assertTrue(sql.contains("mistake_id = ? AND stage = ? AND DATE(answered_at) = ?"), "幂等键只看错题、阶段与日期");
        assertFalse(sql.contains("AND action"), "动作不同也算同一次槽位提交");
        assertFalse(sql.contains("AND result"), "结果不同也算同一次槽位提交");
    }

    /** 当天第一次提交同一阶段：写事件流水并推进状态。 */
    @Test
    void reviewWritesEventAndAdvancesStateOnFirstSubmission() {
        var db = new Stub();
        db.stateRow = stateRow(MistakeReviewRules.REVIEWING, 0);
        var account = new PracticeAccess.Account(7L, 19L, "STUDENT");

        var result = service(db).review(account, new ReviewRequest(1L, MistakeReviewRules.W1_NOON,
                MistakeReviewRules.SELF_TEST, MistakeReviewRules.SMOOTH, true));

        assertFalse(result.repeated());
        assertEquals(2, db.updates.size(), "先写复习事件，再推进错题状态");
        assertTrue(db.updates.get(0).contains("INSERT INTO t_mistake_review_log"));
        assertTrue(db.updates.get(1).contains("UPDATE t_mistake_item"));
        assertEquals(MistakeReviewRules.W1_EVENING, result.nextStage(), "中午提交后下一次是晚上");
    }

    /** 构造 t_mistake_item 单条记录的结果集，供 review 读取当前状态使用。 */
    private static ResultSet stateRow(String state, int relapseCount) {
        var rs = mock(ResultSet.class);
        try {
            when(rs.getLong("id")).thenReturn(1L);
            when(rs.getObject("student_id", Long.class)).thenReturn(7L);
            when(rs.getObject("tenant_id", Long.class)).thenReturn(19L);
            when(rs.getString("question_id")).thenReturn("100");
            when(rs.getObject("knowledge_point_id", Long.class)).thenReturn(null);
            when(rs.getObject("first_wrong_time", LocalDateTime.class)).thenReturn(LocalDateTime.of(2026, 12, 14, 9, 0));
            when(rs.getString("state")).thenReturn(state);
            when(rs.getInt("relapse_count")).thenReturn(relapseCount);
            when(rs.getObject("fixed_at", LocalDateTime.class)).thenReturn(null);
            when(rs.getObject("dormant_at", LocalDateTime.class)).thenReturn(null);
            when(rs.getObject("last_review_at", LocalDateTime.class)).thenReturn(null);
        } catch (java.sql.SQLException error) {
            throw new IllegalStateException(error);
        }
        return rs;
    }
}

