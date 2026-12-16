package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** 成员会员概览是只读接口，但仍要求管理员身份；机构管理员不能借参数查看其他机构。 */
class BillingMembersTest {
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
    void studentCannotReadMembers() {
        TenantContext.setTenantName("STUDENT");
        TenantContext.setTenantId(19L);
        assertThrows(BusinessException.class, () -> billing.members(null, null));
        verifyNoInteractions(db);
    }

    @Test
    void platformAdminMustNameTheInstitution() {
        TenantContext.setTenantName("SUPER_ADMIN");
        assertThrows(BusinessException.class, () -> billing.members(null, null));
        assertThrows(BusinessException.class, () -> billing.members(0L, null));
        verifyNoInteractions(db);
    }
}
