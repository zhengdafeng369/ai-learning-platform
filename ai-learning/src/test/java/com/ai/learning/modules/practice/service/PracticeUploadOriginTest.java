package com.ai.learning.modules.practice.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.*;

class PracticeUploadOriginTest {
    @Test
    void acceptsTheAddressFromTheExplicitlyTrustedLoopbackProxy() {
        var db = mock(JdbcTemplate.class);
        var operations = new PracticeOperations(mock(com.ai.learning.modules.practice.SubjectAvailability.class), db, mock(PracticeService.class), mock(com.ai.learning.modules.billing.PackageUsage.class), mock(com.ai.learning.modules.tenant.service.InstitutionCapacity.class));
        ReflectionTestUtils.setField(operations, "trustLocalUploadProxy", true);
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-AiLearn-Upload-IP", "::ffff:192.0.2.9");
        operations.recordUploadOrigin(17, request);
        verify(db).update("INSERT INTO t_practice_upload_origin(practice_id, source_ip) VALUES (?, ?)",
                17L, "::ffff:192.0.2.9");
    }

    @Test
    void readsTheSocketAddressForADirectClient() {
        var db = mock(JdbcTemplate.class);
        var operations = new PracticeOperations(mock(com.ai.learning.modules.practice.SubjectAvailability.class), db, mock(PracticeService.class), mock(com.ai.learning.modules.billing.PackageUsage.class), mock(com.ai.learning.modules.tenant.service.InstitutionCapacity.class));
        ReflectionTestUtils.setField(operations, "trustLocalUploadProxy", true);
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.10");
        request.addHeader("X-AiLearn-Upload-IP", "192.0.2.20");
        operations.recordUploadOrigin(18, request);
        verify(db).update("INSERT INTO t_practice_upload_origin(practice_id, source_ip) VALUES (?, ?)",
                18L, "192.0.2.10");
    }
}
