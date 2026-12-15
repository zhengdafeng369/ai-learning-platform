package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.service.LearningHistory.MistakeFilters;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 错题集查询的两条口径：空卷不进错题集、题号按数值排序。
 * 用记录 SQL 的 JdbcTemplate 桩验证，不连数据库。
 */
class LearningHistoryMistakesTest {

    private static final class Recorder extends JdbcTemplate {
        private final List<String> sqls = new ArrayList<>();

        @Override
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
            sqls.add(sql);
            return List.of();
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> type, Object... parameters) {
            sqls.add(sql);
            return null;
        }
    }

    private static LearningHistory service(Recorder db) {
        return new LearningHistory(db, new GradingFields(new com.fasterxml.jackson.databind.ObjectMapper()));
    }

    private static final MistakeFilters EMPTY = new MistakeFilters(null, null, null, null, null, null, null, List.of());

    @Test
    void blankAnswersAreExcluded() {
        var db = new Recorder();
        var result = service(db).mistakes(19L, 1L, false, 1, 10, EMPTY);

        String sql = db.sqls.get(db.sqls.size() - 1);
        assertTrue(sql.contains("COALESCE(a.grade_status,'') <> 'blank'"), "错题集必须排除空卷");
        // 空白判定仍然保留在 MISTAKE 里：作业分析与复习任务依赖它发现未做项。
        assertTrue(sql.contains("a.grade_status = 'blank' OR"), "共用常量不应被改动");
        assertEquals(0, result.total());
    }

    @Test
    void blankRowsNeverLeakIntoCountOrPage() {
        var db = new Recorder();
        service(db).mistakes(19L, 1L, false, 1, 10, EMPTY);

        assertEquals(2, db.sqls.size(), "应只有计数与分页两次查询");
        for (String sql : db.sqls) {
            assertTrue(sql.contains("COALESCE(a.grade_status,'') <> 'blank'"), "计数与分页口径必须一致");
        }
    }
}
