package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** 会员收费的管理动作只归平台：机构管理员即使持有 ADMIN 角色也必须被挡在写库之前。 */
class BillingManageScopeTest {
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

    @Test
    void institutionAdminCannotManageCharging() {
        TenantContext.setTenantName("INSTITUTION_ADMIN");
        TenantContext.setTenantId(19L);
        var policy = new BillingService.Policy(true, 30, new BigDecimal("100.00"), 100);
        assertThrows(BusinessException.class, () -> billing.managedPolicy("STUDENT"));
        assertThrows(BusinessException.class, () -> billing.savePolicy("STUDENT", policy));
        assertThrows(BusinessException.class, () -> billing.targets("STUDENT", null));
        assertThrows(BusinessException.class, () -> billing.setExempt("STUDENT", 7L, true));
        assertThrows(BusinessException.class,
                () -> billing.recordPayment("STUDENT", 7L, new BillingService.PaymentCommand("ref", 1)));
        assertThrows(BusinessException.class, billing::payments);
        // 全部在第一次查库之前就拒绝，说明没有出现「先读后拒」的半开放路径。
        verifyNoInteractions(db);
    }

    @Test
    void teacherRoleIsAlsoRejected() {
        TenantContext.setTenantName("TEACHER");
        TenantContext.setTenantId(19L);
        assertThrows(BusinessException.class, () -> billing.targets("STUDENT", null));
        verifyNoInteractions(db);
    }
}
