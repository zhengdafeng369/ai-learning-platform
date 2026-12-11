package com.ai.learning.modules.airuntime;

import com.ai.learning.framework.common.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import java.time.LocalDateTime;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiRuntimeControllerTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final AiRuntimeController controller = new AiRuntimeController(mock(com.ai.learning.modules.practice.SubjectAvailability.class), db, mock(com.ai.learning.modules.auth.service.PhoneChallenges.class));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void institutionAdminCannotReadOrChangePlatformSettings() {
        login("ADMIN");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, controller::get).getStatus());
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("baidu"))).getStatus());
        verifyNoInteractions(db);
    }

    @Test
    void platformAdminCannotSaveAnUnknownProvider() {
        login("SUPER_ADMIN");
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("other"))).getStatus());
        verifyNoInteractions(db);
    }

    @Test
    void staleRevisionCannotOverwriteAnotherAdminsSettings() {
        login("SUPER_ADMIN");
        when(db.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<AiRuntimeController.Settings>>any()))
                .thenReturn(new AiRuntimeController.Settings("aliyun", "aliyun", "aliyun", true, false, false, false, 5L, null));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("baidu"))).getStatus());
    }

    @Test
    void aSwitchRequiresARecentSuccessfulProbeForTheTarget() {
        login("SUPER_ADMIN");
        when(db.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<AiRuntimeController.Settings>>any()))
                .thenReturn(settings("aliyun"));
        when(db.query(anyString(), org.mockito.ArgumentMatchers.<ResultSetExtractor<Boolean>>any(),
                any(LocalDateTime.class), any(LocalDateTime.class), eq("route_baidu"))).thenReturn(false);
        assertEquals(HttpStatus.PRECONDITION_FAILED,
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("baidu"))).getStatus());
    }

    @Test
    void passingProbeAllowsTheSwitch() {
        login("SUPER_ADMIN");
        when(db.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<AiRuntimeController.Settings>>any()))
                .thenReturn(settings("aliyun"), settings("baidu"));
        when(db.query(anyString(), org.mockito.ArgumentMatchers.<ResultSetExtractor<Boolean>>any(),
                any(LocalDateTime.class), any(LocalDateTime.class), eq("route_baidu"))).thenReturn(true);
        when(db.update(anyString(), eq("baidu"), eq("baidu"), eq("baidu"), eq(true), eq(12L), eq(4L)))
                .thenReturn(1);
        assertEquals("baidu", controller.update(settings("baidu")).getData().paperProvider());
    }

    private void login(String role) {
        TenantContext.setTenantName(role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(12L, null, List.of()));
    }

    private AiRuntimeController.Settings settings(String provider) {
        return new AiRuntimeController.Settings(provider, "aliyun", "hybrid", true, false, false, false, 4L, null);
    }
}
