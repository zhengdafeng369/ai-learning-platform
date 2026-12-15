package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.english.service.EnglishProfileService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StudyPeriodTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final WeeklyStudyReport service =
            new WeeklyStudyReport(db, new GradingFields(new ObjectMapper()), mastery(),
                    new EnglishProfileService(db), new SubjectLevelProfileService(db, levelSettings()));

    /** 分层画像的阈值与线上默认值一致，测试只关心报告结构，不校验分层结论。 */
    private static LevelProfileSettings levelSettings() {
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

    private static MasterySettings mastery() {
        var settings = new MasterySettings();
        settings.windowDays = 180;
        settings.decayDays = 60;
        settings.minSamples = 2;
        settings.weakRate = 0.6;
        settings.masteredRate = 0.85;
        settings.carelessDays = 14;
        settings.forgetDays = 45;
        return settings;
    }

    @Test
    void usesCalendarBoundariesForAllPeriods() {
        var date = LocalDate.of(2024, 2, 29);
        assertPeriod("week", date, "2024-02-26", "2024-03-03");
        assertPeriod("month", date, "2024-02-01", "2024-02-29");
        assertPeriod("quarter", date, "2024-01-01", "2024-03-31");
        assertThrows(BusinessException.class, () -> service.report(null, 1L, date, null, "year"));
    }

    @Test
    void latestAnswerCountsOnceWhileKeepingBothSubquestions() throws SQLException {
        var row = mock(ResultSet.class);
        when(row.getString("pid")).thenReturn("2");
        when(row.getString("qid")).thenReturn("3");
        when(row.getString("subject")).thenReturn("JHighSchool_Math");
        when(row.getString("grade_status")).thenReturn("wrong");
        when(row.getString("student_answer")).thenReturn("学生作答");
        when(row.getObject("is_correct", Boolean.class)).thenReturn(false);
        when(row.getObject("cognitive_complexity", Integer.class)).thenReturn(2);
        when(row.getObject("difficulty", Integer.class)).thenReturn(2);
        var date = LocalDate.of(2024, 2, 29);
        when(row.getObject("study_time", java.time.LocalDateTime.class)).thenReturn(date.atStartOfDay());
        when(row.getString("knowledge_points")).thenReturn("""
            [{"knowledge_id":"8","name":"函数图象","subquestion":"1","outcome":"correct","application_complexity":1},
             {"knowledge_id":"8","name":"函数图象","subquestion":"2","outcome":"wrong","application_complexity":2}]
            """);
        JdbcTemplate fixture = new JdbcTemplate() {
            @Override
            public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                if (!sql.contains("a.knowledge_points")) return List.of();
                try {
                    T answer = mapper.mapRow(row, 0);
                    return List.of(answer, answer);
                } catch (SQLException error) {
                    throw new AssertionError(error);
                }
            }

            @Override
            public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
                return List.of();
            }

            @Override
            public <T> T queryForObject(String sql, RowMapper<T> mapper, Object... args) {
                return null;
            }
        };
        var report = new WeeklyStudyReport(fixture, new GradingFields(new ObjectMapper()), mastery(),
                new EnglishProfileService(fixture), new SubjectLevelProfileService(fixture, levelSettings()))
                .report(null, 1L, date, null, "month");
        assertEquals(1, report.current().wrong());
        assertEquals(1, report.complexityResults().get(1).graded());
        assertEquals(1, report.difficultyResults().get(1).graded());
        assertEquals(0, report.difficultyResults().get(0).graded());
        var trend = report.pointTrends().get(0);
        assertEquals("8", trend.id());
        assertEquals(List.of("correct", "wrong"), trend.observations().stream()
                .map(WeeklyStudyReport.PointObservation::outcome).toList());
        assertEquals(1, report.masteryPoints().size());
        assertEquals("函数图象", report.masteryPoints().get(0).name());
        assertEquals("待评估", report.masteryPoints().get(0).status());
    }

    private void assertPeriod(String period, LocalDate date, String from, String to) {
        var report = service.report(null, 1L, date, null, period);
        assertEquals(LocalDate.parse(from), report.current().from());
        assertEquals(LocalDate.parse(to), report.current().to());
        assertEquals(4, report.complexityResults().size());
        assertEquals(4, report.difficultyResults().size());
    }
}
