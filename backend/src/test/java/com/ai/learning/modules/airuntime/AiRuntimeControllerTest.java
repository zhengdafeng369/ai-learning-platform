package com.ai.learning.modules.airuntime;

import com.ai.learning.framework.common.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("volcengine"))).getStatus());
        verifyNoInteractions(db);
    }

    @Test
    void platformAdminCannotSaveAnUnknownOrLegacyProvider() {
        login("SUPER_ADMIN");
        for (String provider : List.of("other", "baidu", "aliyun")) {
            assertEquals(HttpStatus.BAD_REQUEST,
                    assertThrows(ResponseStatusException.class, () -> controller.update(settings(provider))).getStatus());
        }
        verifyNoInteractions(db);
    }

    @Test
    void staleRevisionCannotOverwriteAnotherAdminsSettings() {
        login("SUPER_ADMIN");
        when(db.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<AiRuntimeController.Settings>>any()))
                .thenReturn(new AiRuntimeController.Settings("volcengine", true, 5L, null));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> controller.update(settings("volcengine"))).getStatus());
    }

    @Test
    void platformAdminCanSaveVolcengineOnlyConfig() {
        login("SUPER_ADMIN");
        when(db.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<AiRuntimeController.Settings>>any()))
                .thenReturn(settings("volcengine"), new AiRuntimeController.Settings("volcengine", true, 5L, null));
        when(db.update(anyString(), eq(true), eq(12L), eq(4L))).thenReturn(1);
        assertEquals("volcengine", controller.update(settings("volcengine")).getData().paperProvider());
    }

    private void login(String role) {
        TenantContext.setTenantName(role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(12L, null, List.of()));
    }

    private AiRuntimeController.Settings settings(String provider) {
        return new AiRuntimeController.Settings(provider, true, 4L, null);
    }
}
