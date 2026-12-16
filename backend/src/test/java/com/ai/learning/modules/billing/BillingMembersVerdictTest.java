package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 总判定必须与 access() 同序，否则机构端看到的「可用」会与实际访问权限不一致。 */
class BillingMembersVerdictTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final CooperationService cooperation = mock(CooperationService.class);
    private final BillingEntitlements entitlements = new BillingEntitlements(db, cooperation);
    private final BillingService billing = new BillingService(db, cooperation, entitlements,
            new BillingMembers(db, cooperation, entitlements),
            new BillingPayments(db, mock(InstitutionWallet.class), cooperation, entitlements));

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);
    private static final BillingService.Policy PAID = new BillingService.Policy(true, 30,
            new BigDecimal("100.00"), 100);
    private static final BillingService.Policy FREE = new BillingService.Policy(false, 0,
            BigDecimal.ZERO, 100);
    private static final BillingService.Verdict ORG_OK = new BillingService.Verdict(true, "免费使用", null);

    private BillingService.Verdict judge(String role, String mode, boolean orgDisabled, boolean orgLapsed,
                                         BillingService.Verdict orgAccess, boolean exempt,
                                         BillingService.Policy policy, LocalDate created,
                                         LocalDate paid, LocalDate trial, LocalDate grant) {
        return billing.verdict(role, mode, false, orgDisabled, orgLapsed, orgAccess, exempt, policy,
                created == null ? null : created.atStartOfDay(), paid, trial, grant, TODAY);
    }

    @Test
    void disabledOrganizationBlocksEveryone() {
        var verdict = judge("STUDENT", "DEEP", true, false, ORG_OK, false, FREE, TODAY, null, null, null);
        assertFalse(verdict.usable());
        assertEquals("机构账号已禁用", verdict.reason());
    }

    @Test
    void lapsedOrganizationSubscriptionBlocksEveryone() {
        var verdict = judge("TEACHER", "LEGACY", false, true, ORG_OK, false, FREE, TODAY, null, null, null);
        assertFalse(verdict.usable());
        assertEquals("机构订阅已到期", verdict.reason());
    }

    @Test
    void deepStudentNeedsInstitutionGrantEvenWhenPolicyIsFree() {
        var verdict = judge("STUDENT", "DEEP", false, false, ORG_OK, false, FREE, TODAY, null, null, null);
        assertFalse(verdict.usable());
        assertEquals("请联系机构开通会员", verdict.reason());
    }

    @Test
    void deepStudentWithGrantIsUsable() {
        LocalDate until = TODAY.plusDays(20);
        var verdict = judge("STUDENT", "DEEP", false, false, ORG_OK, false, PAID, TODAY, null, null, until);
        assertTrue(verdict.usable());
        assertEquals(until, verdict.until());
    }

    @Test
    void legacyStudentFallsBackToOwnTrialWindow() {
        var verdict = judge("STUDENT", "LEGACY", false, false, ORG_OK, false, PAID, TODAY.minusDays(5),
                null, null, null);
        assertTrue(verdict.usable());
        assertEquals("免费试用", verdict.reason());
        assertEquals(TODAY.plusDays(24), verdict.until());
    }

    @Test
    void legacyStudentWithoutPaymentIsBlockedWhenOrganizationIsNotUsable() {
        var orgBlocked = new BillingService.Verdict(false, "机构订阅已到期", null);
        var verdict = judge("STUDENT", "LEGACY", false, false, orgBlocked, false, PAID, TODAY, null, null, null);
        assertFalse(verdict.usable());
        assertEquals("机构订阅已到期", verdict.reason());
    }

    @Test
    void teacherWithoutPolicyIsFree() {
        var verdict = judge("TEACHER", "LEGACY", false, false, ORG_OK, false, FREE, TODAY, null, null, null);
        assertTrue(verdict.usable());
        assertEquals("免费使用", verdict.reason());
    }

    @Test
    void paidMemberOutranksOrganizationTrial() {
        var orgTrial = new BillingService.Verdict(true, "免费试用", TODAY.plusDays(3));
        LocalDate paid = TODAY.plusDays(40);
        var verdict = judge("TEACHER", "LEGACY", false, false, orgTrial, false, PAID, TODAY, paid, null, null);
        assertTrue(verdict.usable());
        assertEquals("会员有效", verdict.reason());
        assertEquals(paid, verdict.until());
    }

    @Test
    void temporaryTrialWinsOverExpiredPayment() {
        LocalDate trial = TODAY.plusDays(10);
        var verdict = judge("STUDENT", "GENERAL", false, false, ORG_OK, false, PAID, TODAY, null, trial, null);
        assertTrue(verdict.usable());
        assertEquals("临时试用", verdict.reason());
    }

    @Test
    void expiredAccountIsReported() {
        var verdict = judge("STUDENT", "GENERAL", false, false, ORG_OK, false, PAID, TODAY.minusDays(60),
                null, null, null);
        assertFalse(verdict.usable());
        assertEquals("账号未缴费或使用期已到期，请联系管理员", verdict.reason());
    }

    @Test
    void exemptMemberIsFree() {
        var verdict = judge("STUDENT", "GENERAL", false, false, ORG_OK, true, PAID, TODAY, null, null, null);
        assertTrue(verdict.usable());
        assertEquals("免费使用", verdict.reason());
    }

    @Test
    void verdictIgnoresTenantContext() {
        // 纯函数不依赖登录上下文，避免在平台管理员视角下误判机构成员。
        TenantContext.clear();
        var verdict = judge("STUDENT", "DEEP", false, false, ORG_OK, false, PAID, TODAY.minusDays(30),
                null, null, null);
        assertFalse(verdict.usable());
    }
}
