package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 学生上传前的待完成作业门槛。 */
class ClassPaperPendingUploadTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final ClassPaperAssignments assignments = new ClassPaperAssignments(db, new ObjectMapper(), mock(PracticeAccess.class));

    @BeforeEach
    void studentIdentity() {
        TenantContext.setTenantId(4L);
        TenantContext.setTenantName("STUDENT");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(8L, null, List.of()));
    }

    @AfterEach
    void clearIdentity() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void noPendingAssignmentRejectsStudentUpload() {
        when(db.queryForObject(anyString(), eq(Boolean.class), any(), any(), any())).thenReturn(false);

        assertFalse(assignments.hasPendingAssignmentForUpload());
        verify(db).queryForObject(contains("OR p.status=3"), eq(Boolean.class),
                eq(8L), eq(4L), any(LocalDateTime.class));
    }

    @Test
    void pendingAssignmentAllowsStudentUploadGate() {
        when(db.queryForObject(anyString(), eq(Boolean.class), any(), any(), any())).thenReturn(true);

        assertTrue(assignments.hasPendingAssignmentForUpload());
    }

    @Test
    void nonPendingAssignmentIsRejected() {
        when(db.queryForObject(anyString(), eq(Boolean.class), any(), any(), any(), any())).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> assignments.requirePendingAssignmentForUpload(77L));
        assertEquals("这份作业不是待完成状态，无法上传", error.getMessage());
    }

    @Test
    void pendingAssignmentSpecificGateAccepts() {
        when(db.queryForObject(anyString(), eq(Boolean.class), any(), any(), any(), any())).thenReturn(true);

        assertDoesNotThrow(() -> assignments.requirePendingAssignmentForUpload(77L));
        verify(db).queryForObject(contains("s.assignment_id=?"), eq(Boolean.class),
                eq(77L), eq(8L), eq(4L), any(LocalDateTime.class));
    }
}
