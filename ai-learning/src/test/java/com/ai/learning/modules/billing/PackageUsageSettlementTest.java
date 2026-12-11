package com.ai.learning.modules.billing;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.ResultSet;
import java.util.List;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PackageUsageSettlementTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final PackageUsage usage = new PackageUsage(db, mock(PlatformTransactionManager.class));

    @Test
    void manualReviewSettlesOneReservationAndReleasesTheRest() throws Exception {
        reservation("RESERVED");
        usage.settleManualGrading(13L);
        verify(db).update("UPDATE t_package_usage SET state='DONE' WHERE id=?", "selected");
        verify(db).update(contains("SET state='RELEASED'"), eq(13L));
    }

    @Test
    void manualReviewKeepsAnExistingDebitWithoutChargingAgain() throws Exception {
        reservation("DONE");
        usage.settleManualGrading(13L);
        verify(db, never()).update("UPDATE t_package_usage SET state='DONE' WHERE id=?", "selected");
        verify(db).update(contains("SET state='RELEASED'"), eq(13L));
    }

    private void reservation(String state) throws Exception {
        when(db.query(contains("FROM v_practice_grading_chargeable"),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Boolean>>any(), eq(13L))).thenReturn(true);
        ResultSet record = mock(ResultSet.class);
        when(record.getString("id")).thenReturn("selected");
        when(record.getString("state")).thenReturn(state);
        when(db.query(contains("ORDER BY (state='DONE')"),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(13L)))
                .thenAnswer(call -> List.of(call.<RowMapper<Object>>getArgument(1).mapRow(record, 0)));
    }
}
