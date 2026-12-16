package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BillingTrialGrantTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final CooperationService cooperation = mock(CooperationService.class);
    private final BillingEntitlements entitlements = new BillingEntitlements(db, cooperation);
    private final BillingService billing = new BillingService(db, cooperation, entitlements,
            new BillingMembers(db, cooperation, entitlements),
            new BillingPayments(db, mock(InstitutionWallet.class), cooperation, entitlements));

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    private void asPlatform() {
        TenantContext.setTenantName("SUPER_ADMIN");
    }

    @Test
    void trialGrantIsPlatformOnly() {
        TenantContext.setTenantName("INSTITUTION_ADMIN");
        TenantContext.setTenantId(19L);
        assertThrows(BusinessException.class,
                () -> billing.grantTrial("STUDENT", 7L, LocalDate.now().plusDays(10)));
        assertThrows(BusinessException.class, () -> billing.revokeTrial("STUDENT", 7L));
        assertThrows(BusinessException.class, billing::trialGrants);
        verifyNoInteractions(db);
    }

    @Test
    void trialExpiryMustStayWithinOneYearFromToday() {
        asPlatform();
        LocalDate today = LocalDate.now();
        assertThrows(BusinessException.class, () -> billing.grantTrial("STUDENT", 7L, today.minusDays(1)));
        assertThrows(BusinessException.class, () -> billing.grantTrial("STUDENT", 7L, today.plusDays(366)));
        assertThrows(BusinessException.class, () -> billing.grantTrial("STUDENT", 7L, null));
        verifyNoInteractions(db);
    }

    @Test
    void trialIsStoredUntilEndOfSelectedDay() {
        asPlatform();
        when(db.queryForList(anyString(), eq(Long.class), any(), any(), any(), any())).thenReturn(List.of(0L));
        LocalDate until = LocalDate.now().plusDays(30);
        billing.grantTrial("STUDENT", 7L, until);
        verify(db).update(contains("ON DUPLICATE KEY UPDATE expires_at"), eq("STUDENT"), eq(7L),
                eq(until.atTime(23, 59, 59)));
    }

    @Test
    void trialTargetMustBelongToPlatformScope() {
        asPlatform();
        when(db.queryForList(anyString(), eq(Long.class), any(), any(), any(), any())).thenReturn(List.of());
        assertThrows(BusinessException.class,
                () -> billing.grantTrial("TEACHER", 8L, LocalDate.now().plusDays(1)));
    }

    @Test
    void revokeRemovesTheGrant() {
        asPlatform();
        billing.revokeTrial("INSTITUTION", 19L);
        verify(db).update(contains("DELETE FROM t_access_trial_grant"), eq("INSTITUTION"), eq(19L));
    }
}
