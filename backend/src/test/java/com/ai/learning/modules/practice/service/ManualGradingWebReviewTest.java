package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.entity.Practice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManualGradingWebReviewTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final PracticeAccess access = mock(PracticeAccess.class);
    private final PracticeService practices = mock(PracticeService.class);
    private final ManualGrading grading = new ManualGrading(db, access, practices, mock(com.ai.learning.modules.billing.PackageUsage.class),
            mock(com.ai.learning.modules.permissions.FeaturePermissions.class));
    private final PracticeAccess.Account reviewer = new PracticeAccess.Account(7L, null, "SUPER_ADMIN");

    @BeforeEach
    void pendingQuestion() throws Exception {
        Practice practice = new Practice();
        practice.setId(10L);
        practice.setStatus((byte) 2);
        when(practices.getById(10L)).thenReturn(practice);
        when(access.canRead(reviewer, practice)).thenReturn(true);
        when(db.query(contains("SELECT status FROM t_practice"),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Integer>>any(), eq(10L), eq(10L))).thenReturn(2);
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(30L);
        when(row.getInt("question_no")).thenReturn(8);
        when(row.getBigDecimal("score")).thenReturn(BigDecimal.valueOf(5));
        when(row.getString("subject")).thenReturn("JHighSchool_Math");
        when(db.query(contains("q.question_no"),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(10L), eq(20L), eq(false)))
                .thenAnswer(call -> List.of(call.<RowMapper<Object>>getArgument(1).mapRow(row, 0)));
        when(db.queryForObject(contains("SUM(CASE WHEN a.grade_status IN"),
                org.mockito.ArgumentMatchers.<RowMapper<ManualGrading.Totals>>any(), eq(10L)))
                .thenReturn(new ManualGrading.Totals(BigDecimal.valueOf(5), 0, 1, 0, 0));
    }

    @Test
    void agreesWithCurrentOptionContents() {
        var data = new ManualGrading.Submission("B", BigDecimal.valueOf(5), false, "已对照原图", review(8));
        assertEquals(1, grading.submit(reviewer, 10L, 20L, data).correct());
    }

    @Test
    void rejectsWrongOptionAndForeignQuestionNumber() {
        var wrong = new ManualGrading.Submission("A", BigDecimal.valueOf(5), false, "已对照原图", review(8));
        assertThrows(BusinessException.class, () -> grading.submit(reviewer, 10L, 20L, wrong));
        var foreign = new ManualGrading.Submission("B", BigDecimal.valueOf(5), false, "已对照原图", review(1));
        assertThrows(BusinessException.class, () -> grading.submit(reviewer, 10L, 20L, foreign));
    }

    private ManualGrading.WebReview review(int number) {
        return new ManualGrading.WebReview(number, "已知 x=1，求 x+2", "选择题",
                List.of(new ManualGrading.ReviewOption("A", "x-2"),
                        new ManualGrading.ReviewOption("B", "x+2")),
                "B", List.of("代入并核对选项 B"), List.of("代数式"), BigDecimal.valueOf(5));
    }
}
