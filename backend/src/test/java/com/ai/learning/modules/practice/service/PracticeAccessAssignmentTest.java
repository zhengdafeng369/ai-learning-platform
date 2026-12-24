package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.teacherStudent.service.TeacherStudentScope;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 作业交卷练习的教师可见范围回归：责任教师、本班任课教师可读，其他教师不可读。
 */
class PracticeAccessAssignmentTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final TeacherStudentScope students = mock(TeacherStudentScope.class);
    private final PracticeAccess access = new PracticeAccess(db, students);

    private static PracticeAccess.Account account(long id, String role) {
        return new PracticeAccess.Account(id, 4L, role);
    }

    private static Practice practice(long id, long studentId) {
        var practice = new Practice();
        practice.setId(id);
        practice.setTenantId(4L);
        practice.setUserId(studentId);
        practice.setStudentCode(Long.toString(studentId));
        practice.setDeleted(false);
        return practice;
    }

    @SuppressWarnings("unchecked")
    private void assignment(long ownerTeacherId, Long classId) {
        when(db.query(contains("FROM t_class_paper_submission assignment_submission"),
                any(ResultSetExtractor.class), any()))
                .thenReturn(new PracticeAccess.AssignmentScope(ownerTeacherId, classId));
    }

    @SuppressWarnings("unchecked")
    private void classTeacherVisible(boolean visible) {
        when(db.query(contains("FROM t_class_user class_teacher"),
                any(ResultSetExtractor.class), any()))
                .thenReturn(visible);
    }

    @Test
    void ownerTeacherCanReadSubmittedAssignment() {
        assignment(7L, 30L);

        assertTrue(access.canRead(account(7L, "TEACHER"), practice(100L, 8L)));
    }

    @Test
    void assignedClassTeacherCanReadSubmittedAssignment() {
        assignment(7L, 30L);
        classTeacherVisible(true);

        assertTrue(access.canRead(account(11L, "TEACHER"), practice(100L, 8L)));
    }

    @Test
    void unrelatedTeacherCannotReadSubmittedAssignmentEvenForSameStudentScope() {
        assignment(7L, 30L);
        classTeacherVisible(false);

        assertFalse(access.canRead(account(12L, "TEACHER"), practice(100L, 8L)));
        verify(students, never()).readableStudents(any(), any());
    }

    @Test
    void individualAssignmentHasNoClassTeacherReadAccess() {
        assignment(7L, null);

        assertFalse(access.canRead(account(11L, "TEACHER"), practice(100L, 8L)));
    }

    @Test
    void institutionAdminAndPlatformStillReadAllAssignmentPractices() {
        assertTrue(access.canRead(account(20L, "ADMIN"), practice(100L, 8L)));
        assertTrue(access.canRead(new PracticeAccess.Account(1L, null, "SUPER_ADMIN"), practice(100L, 8L)));
    }

    @Test
    void submittingStudentCanReadOwnAssignmentPractice() {
        assertTrue(access.canRead(account(8L, "STUDENT"), practice(100L, 8L)));
    }

    @Test
    void teacherRecordListGetsAssignmentVisibilityRestriction() {
        var wrapper = new LambdaQueryWrapper<Practice>();

        access.restrictAssignmentRead(wrapper, account(7L, "TEACHER"));

        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("t_class_paper_submission"));
        assertTrue(sql.contains("assignment.teacher_id = #{ew.paramNameValuePairs.MPGENVAL1}"));
        assertTrue(sql.contains("class_teacher.user_id = #{ew.paramNameValuePairs.MPGENVAL2}"));
        assertTrue(wrapper.getParamNameValuePairs().containsValue(7L));
    }

    @Test
    void adminRecordListIsNotRestrictedByAssignmentScope() {
        var wrapper = new LambdaQueryWrapper<Practice>();

        access.restrictAssignmentRead(wrapper, account(20L, "ADMIN"));

        assertFalse(wrapper.getSqlSegment().contains("t_class_paper_submission"));
    }
}
