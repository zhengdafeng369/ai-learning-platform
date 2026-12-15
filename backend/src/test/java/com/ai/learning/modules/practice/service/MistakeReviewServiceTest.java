package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.service.MistakeReviewService.FinalItem;
import com.ai.learning.modules.practice.service.MistakeReviewService.PlanItem;
import com.ai.learning.modules.practice.service.MistakeReviewService.ReviewRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 错题复习服务的口径：无权限范围返回空结果、月度统计按自然月聚合、周计划排除已修正并追加月末回归、期末清单排序固定。
 * 用记录 SQL 的 JdbcTemplate 桩验证，不连数据库。
 */
class MistakeReviewServiceTest {

    private static final class Stub extends JdbcTemplate {
        private final List<String> sqls = new ArrayList<>();
        private final List<Object[]> arguments = new ArrayList<>();
        private List<PlanItem> active = List.of();
        private List<PlanItem> monthly = List.of();
        private List<FinalItem> finalItems = List.of();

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
            return List.of();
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
    void finalReviewKeepsFixedOrderingAndLimit() {
        var db = new Stub();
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

        assertEquals(2, db.sqls.size());
        assertTrue(db.sqls.stream().allMatch(sql -> sql.contains("a.question_id = m.question_id")),
                "周计划与期末清单都按当前判错口径过滤");
        assertTrue(db.sqls.stream().allMatch(sql -> sql.contains("COALESCE(a.grade_status,'') <> 'blank'")),
                "排除空卷的口径与错题集派生查询一致");
    }
}
