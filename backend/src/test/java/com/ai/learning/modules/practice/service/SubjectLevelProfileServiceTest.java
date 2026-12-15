package com.ai.learning.modules.practice.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 学科隔离：单科报告只取该学科，全科报告才取白名单全集，白名单外的学科直接不输出。
 * 用记录参数的 JdbcTemplate 桩验证，不连数据库。
 */
class SubjectLevelProfileServiceTest {

    /** 记录每次取数用的 SQL 与参数，供断言使用。 */
    private static final class Recorder extends JdbcTemplate {
        private final List<String> sqls = new ArrayList<>();
        private final List<Object[]> args = new ArrayList<>();

        @Override
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
            sqls.add(sql);
            args.add(parameters);
            return List.of();
        }

        @Override
        public <T> T queryForObject(String sql, RowMapper<T> mapper, Object... parameters) {
            sqls.add(sql);
            args.add(parameters);
            return null;
        }
    }

    private static LevelProfileSettings settings() {
        var settings = new LevelProfileSettings();
        settings.minValid = 8;
        settings.minLevelSamples = 3;
        settings.highConfidenceSample = 30;
        settings.weakRateBelow = 70;
        settings.advancedRateAtLeast = 90;
        settings.stabilityWindow = 5;
        settings.stabilityMin = 3;
        settings.subjects = "JHighSchool_English,SHighSchool_English,SHighSchool_Math,SHighSchool_Chinese";
        settings.overrides = "";
        return settings;
    }

    private static boolean contains(Object[] parameters, String value) {
        return parameters != null && List.of(parameters).contains(value);
    }

    @Test
    void singleSubjectOnlyQueriesThatSubject() {
        var db = new Recorder();
        var profile = new SubjectLevelProfileService(db, settings())
                .profile(19L, 2067904837332308468L, "SHighSchool_Math", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13));

        assertTrue(db.sqls.get(0).contains("p.subject IN (?)"), "单科应只有一个学科占位符");
        assertTrue(contains(db.args.get(0), "SHighSchool_Math"));
        assertFalse(contains(db.args.get(0), "SHighSchool_English"), "单科取数不能带其它学科");
        assertEquals(List.of("SHighSchool_Math"), profile.subjects());
        assertEquals("unknown", profile.level(), "样本为空时不下结论");
    }

    @Test
    void wholeReportQueriesWhitelistOnly() {
        var db = new Recorder();
        var profile = new SubjectLevelProfileService(db, settings())
                .profile(null, 1L, null, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13));

        assertTrue(db.sqls.get(0).contains("p.subject IN (?,?,?,?)"), "全科应按白名单四个学科取数");
        assertEquals(4, profile.subjects().size());
        // 参数顺序固定：租户、学生三件套、学科、周期上下界。
        assertEquals(null, db.args.get(0)[0]);
        assertEquals("1", db.args.get(0)[1]);
        assertEquals("JHighSchool_English", db.args.get(0)[3]);
    }

    @Test
    void unknownSubjectIsNotCovered() {
        var service = new SubjectLevelProfileService(new Recorder(), settings());
        assertTrue(service.covers(null));
        assertTrue(service.covers(" "));
        assertTrue(service.covers("SHighSchool_Chinese"));
        assertFalse(service.covers("Demo_Subject"));
    }
}
