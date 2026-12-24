package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.PackageUsage;
import com.ai.learning.modules.permissions.FeaturePermissions;
import com.ai.learning.modules.practice.SubjectAvailability;
import com.ai.learning.modules.practice.assignment.ClassPaperAssignments;
import com.ai.learning.modules.practice.dto.PracticeUploadDTO;
import com.ai.learning.modules.practice.service.PracticeOperations;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.tenant.service.InstitutionCapacity;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.service.UserService;
import com.ai.learning.framework.util.FileStorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PracticeUploadHandlerPendingTest {
    private final PracticeService practices = mock(PracticeService.class);
    private final ClassPaperAssignments papers = mock(ClassPaperAssignments.class);
    private final FeaturePermissions permissions = mock(FeaturePermissions.class);
    private final PracticeOperations operations = mock(PracticeOperations.class);
    private final FileStorageService files = mock(FileStorageService.class);
    private final InstitutionCapacity capacity = mock(InstitutionCapacity.class);
    private final UserService users = mock(UserService.class);
    private final PackageUsage packageUsage = mock(PackageUsage.class);
    private final SubjectAvailability subjects = mock(SubjectAvailability.class);
    private final PracticeUploadHandler handler = new PracticeUploadHandler(
            practices, papers, permissions, operations, files, capacity, users, packageUsage, subjects);

    @BeforeEach
    void studentIdentity() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(8L, null, List.of()));
        var user = new User();
        user.setId(8L);
        user.setTenantId(4L);
        user.setRole("STUDENT");
        user.setUserType("STUDENT");
        when(users.getById(8L)).thenReturn(user);
    }

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    private static PracticeUploadDTO uploadWithoutAssignment() {
        var dto = new PracticeUploadDTO();
        dto.setTitle("作业");
        dto.setSubject("JHighSchool_Math");
        return dto;
    }

    @Test
    void studentWithoutPendingAssignmentIsRejectedBeforeFileValidation() {
        when(papers.hasPendingAssignmentForUpload()).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> handler.upload(uploadWithoutAssignment(), new MockHttpServletRequest()));

        assertEquals("当前没有待完成的作业，无法上传", error.getMessage());
        verify(papers).hasPendingAssignmentForUpload();
        verify(permissions, never()).allows("STUDENT", "/api/practice/assignments/77/submit", "POST");
    }

    @Test
    void studentWithPendingAssignmentMustUseThatAssignmentEntry() {
        when(papers.hasPendingAssignmentForUpload()).thenReturn(true);

        BusinessException error = assertThrows(BusinessException.class,
                () -> handler.upload(uploadWithoutAssignment(), new MockHttpServletRequest()));

        assertEquals("请从待完成作业进入上传", error.getMessage());
        verify(papers).hasPendingAssignmentForUpload();
        verify(permissions, never()).allows("STUDENT", "/api/practice/assignments/77/submit", "POST");
    }

    @Test
    void studentWithAssignmentMustPassPendingGateForThatAssignment() {
        doThrow(new BusinessException("这份作业不是待完成状态，无法上传"))
                .when(papers).requirePendingAssignmentForUpload(77L);
        var dto = uploadWithoutAssignment();
        dto.setAssignmentId(77L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> handler.upload(dto, new MockHttpServletRequest()));

        assertEquals("这份作业不是待完成状态，无法上传", error.getMessage());
        verify(papers).requirePendingAssignmentForUpload(77L);
        verify(permissions, never()).allows("STUDENT", "/api/practice/assignments/77/submit", "POST");
    }
}
