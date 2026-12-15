package com.ai.learning.modules.practice.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 错题对账的口径：一条 INSERT ... SELECT 覆盖全量或增量、幂等且不改复习状态、
 * 排除空卷与未判定作答、定时开关关闭时不执行。用记录 SQL 的 JdbcTemplate 桩验证，不连数据库。
 */
class MistakeReconcileServiceTest {

    private static final class Stub extends JdbcTemplate {
        private final List<String> sqls = new ArrayList<>();
        private final List<Object[]> arguments = new ArrayList<>();
        private int affected = 3;

        @Override
        public int update(String sql, Object... parameters) {
            sqls.add(sql);
            arguments.add(parameters);
            return affected;
        }
    }

    private static MistakeReconcileService service(Stub db, boolean enabled) {
        // 默认间隔 5 分钟、窗口用默认值 0（全量），与线上默认配置一致。
        return new MistakeReconcileService(db, enabled, 300000L, 0L);
    }

    @Test
    void windowNeverSmallerThanIntervalOrFloor() {
        // 窗口配置 0 表示全量对账。
        assertEquals(0, MistakeReconcileService.effectiveWindowMinutes(300000L, 0L));
        // 间隔很短时，窗口被 1 小时下限托底。
        assertEquals(60, MistakeReconcileService.effectiveWindowMinutes(60000L, 10L));
        // 间隔调大到 2 小时，窗口自动取两倍间隔，不会漏账。
        assertEquals(240, MistakeReconcileService.effectiveWindowMinutes(7200000L, 60L));
        // 配置值大于两者时以配置为准。
        assertEquals(600, MistakeReconcileService.effectiveWindowMinutes(60000L, 600L));
    }

    @Test
    void reconcileUpsertsAndKeepsReviewState() {
        var db = new Stub();
        int rows = service(db, true).reconcile();

        assertEquals(3, rows);
        assertEquals(1, db.sqls.size(), "一条 SQL 处理全量，不逐题查库");
        String sql = db.sqls.get(0);
        assertTrue(sql.contains("INSERT INTO t_mistake_item"), "写入错题状态表");
        assertTrue(sql.contains("ON DUPLICATE KEY UPDATE"), "重复对账幂等");
        String update = sql.substring(sql.indexOf("ON DUPLICATE KEY UPDATE"));
        assertTrue(update.contains("updated_time = VALUES(updated_time)"));
        assertFalse(update.contains("state"), "对账不得推进复习状态");
        assertFalse(update.contains("relapse_count"), "对账不得累计复发次数");
        assertFalse(update.contains("fixed_at"), "对账不得改写修正时间");
        assertFalse(update.contains("dormant_at"), "对账不得改写休眠时间");
        assertFalse(update.contains("last_review_at"), "对账不得改写复习时间");
        assertFalse(update.contains("first_wrong_time"), "对账不得改写排期锚点");
        assertEquals(MistakeReviewRules.PENDING, db.arguments.get(0)[0], "新登记的一律为待巩固");
        assertEquals(3, db.arguments.get(0).length, "全量只带状态与创建、更新时间");
    }

    @Test
    void reconcileExcludesBlankAndUngradedAnswers() {
        var db = new Stub();
        service(db, true).reconcile();

        String sql = db.sqls.get(0);
        assertTrue(sql.contains("COALESCE(a.grade_status,'') <> 'blank'"), "空卷不进错题");
        assertTrue(sql.contains("COALESCE(a.grade_status,'') <> 'ungraded'"), "未判定不进错题");
        assertTrue(sql.contains("COALESCE(a.error_reason,'') NOT IN ('未识别到完整有效作答','未作答')"));
        assertTrue(sql.contains("COALESCE(TRIM(a.student_answer),'') NOT IN ('','未作答')"), "空作答不进错题");
        assertTrue(sql.contains("a.is_correct = 0"), "只登记判错的作答");
        assertTrue(sql.contains("COALESCE(p.deleted,0) = 0"));
        assertTrue(sql.contains("p.finish_time IS NOT NULL"), "未批改完成的练习不登记");
        assertTrue(sql.contains("q.deleted = 0"), "已删除的题目不登记");
        assertTrue(sql.contains("COALESCE(enrolled.id, legacy.id, fallback.id) IS NOT NULL"), "无法定位学生时跳过");
    }

    /** 主路径（student_code 即用户 ID、或归属人 user_no 匹配）成功时，兜底连接必须不生效。 */
    @Test
    void fallbackJoinOnlyWhenPrimaryPathsFail() {
        var db = new Stub();
        service(db, true).reconcile();

        String sql = db.sqls.get(0);
        assertTrue(sql.contains("LEFT JOIN t_user legacy ON enrolled.id IS NULL AND legacy.id = p.user_id"),
                "第二条路径只在直接解析失败后尝试");
        assertTrue(sql.contains("LEFT JOIN t_user fallback ON enrolled.id IS NULL AND legacy.id IS NULL"),
                "兜底要求前两条路径都未命中");
    }

    /** 兜底只用 user_no 等值匹配真实学生：租户一致、角色学生、未删除，不允许写入无主记录。 */
    @Test
    void fallbackMatchesUserNoScopedByTenantRoleAndDeletion() {
        var db = new Stub();
        service(db, true).reconcile();

        String sql = db.sqls.get(0);
        int fallback = sql.indexOf("LEFT JOIN t_user fallback");
        assertTrue(fallback > 0);
        String clause = sql.substring(fallback, sql.indexOf("WHERE COALESCE(p.deleted,0) = 0"));
        assertTrue(clause.contains("fallback.user_no = p.student_code"), "按学生编号等值回连 t_user");
        assertTrue(clause.contains("fallback.tenant_id <=> p.tenant_id"), "必须在同一租户内解析");
        assertTrue(clause.contains("fallback.role = 'STUDENT'"), "只认学生账号");
        assertTrue(clause.contains("fallback.deleted = 0"), "已删除账号不参与");
        assertTrue(sql.contains("SELECT p.tenant_id, COALESCE(enrolled.id, legacy.id, fallback.id)"),
                "入账学生 ID 取三条路径中第一个命中的");
    }

    /** 三条路径都解析不出时整行跳过：不拿练习归属人 p.user_id 凑数，避免写入无主记录。 */
    @Test
    void unresolvedStudentIsSkippedInsteadOfGuessingOwner() {
        var db = new Stub();
        service(db, true).reconcile();

        String sql = db.sqls.get(0);
        assertFalse(sql.contains("COALESCE(enrolled.id, legacy.id, p.user_id)"), "兜底不能直接信任练习归属人");
        assertFalse(sql.contains("COALESCE(enrolled.id, legacy.id, fallback.id, p.user_id)"));
        assertTrue(sql.contains("AND COALESCE(enrolled.id, legacy.id, fallback.id) IS NOT NULL"),
                "解析不出学生账号时由 WHERE 整行过滤");
    }

    @Test
    void reconcileSincePassesIncrementalLowerBound() {
        var db = new Stub();
        var since = LocalDateTime.of(2026, 12, 1, 0, 0);
        service(db, true).reconcileSince(since);

        String sql = db.sqls.get(0);
        assertTrue(sql.contains("ON DUPLICATE KEY UPDATE"), "增量与全量共用同一条 SQL");
        assertTrue(sql.contains("GREATEST(p.finish_time, COALESCE(a.update_time, p.finish_time)) >= ?"),
                "增量按批改完成时间与作答更新时间取大");
        assertEquals(4, db.arguments.get(0).length);
        assertEquals(since, db.arguments.get(0)[3]);
    }

    @Test
    void reconcileSinceWithoutBoundFallsBackToFullScan() {
        var db = new Stub();
        service(db, true).reconcileSince(null);

        assertFalse(db.sqls.get(0).contains("GREATEST("), "时间下界为空时按全量处理");
        assertEquals(3, db.arguments.get(0).length);
    }

    @Test
    void scheduledReconcileSkipsWhenDisabled() {
        var db = new Stub();
        service(db, false).scheduledReconcile();

        assertTrue(db.sqls.isEmpty(), "开关关闭时连数据库都不碰");
    }

    @Test
    void scheduledReconcileRunsIncrementalWhenEnabled() {
        var db = new Stub();
        // 窗口配成 120 分钟：定时任务走增量而不是全量。
        new MistakeReconcileService(db, true, 300000L, 120L).scheduledReconcile();

        assertEquals(1, db.sqls.size());
        assertTrue(db.sqls.get(0).contains("GREATEST("), "配置了窗口就走增量");
        assertInstanceOf(LocalDateTime.class, db.arguments.get(0)[3]);
        assertTrue(Arrays.asList(db.arguments.get(0)).contains("pending"));
    }

    @Test
    void scheduledReconcileFallsBackToFullScanWhenWindowIsZero() {
        var db = new Stub();
        new MistakeReconcileService(db, true, 300000L, 0L).scheduledReconcile();

        assertEquals(1, db.sqls.size());
        assertFalse(db.sqls.get(0).contains("GREATEST("), "窗口为 0 时每轮全量对账");
    }
}
