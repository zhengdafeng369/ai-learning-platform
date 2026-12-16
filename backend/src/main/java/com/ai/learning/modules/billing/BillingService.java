package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BillingService {
    private final JdbcTemplate db;
    private final CooperationService cooperation;
    private final BillingEntitlements entitlements;
    private final BillingMembers memberViews;
    private final BillingPayments paymentLedger;

    public record Policy(boolean paymentRequired, int trialDays, BigDecimal price, int discountPercent) {}
    public record Access(boolean allowed, String reason, LocalDate validUntil, boolean canViewHistory) {
        public Access(boolean allowed, String reason, LocalDate validUntil) {
            this(allowed, reason, validUntil, allowed);
        }
    }

    public record Target(String id, String name, boolean exempt, BigDecimal paymentAmount, List<RechargeService.Plan> plans) {}
    public record Payment(String id, String audience, String targetId, String targetName, BigDecimal amount,
                          LocalDate from, LocalDate until, String reference, LocalDateTime createdAt) {}
    public record PaymentCommand(String reference, Integer months) {}

    public long managementScope() {
        return entitlements.managementScope();
    }

    public Long currentUser() {
        return entitlements.currentUser();
    }

    public Access access(Long id, Long tenant, String role) {
        return entitlements.access(id, tenant, role);
    }

    public boolean hasPurchasedStudentAccess(long student, Long tenant) {
        return entitlements.hasPurchasedStudentAccess(student, tenant);
    }

    public Policy managedPolicy(String audience) {
        entitlements.requirePlatform();
        return entitlements.policy(entitlements.scopeFor(audience), audience);
    }

    public void savePolicy(String audience, Policy policy) {
        entitlements.requirePlatform();
        long scope = entitlements.scopeFor(audience);
        if (policy.trialDays() < 0 || policy.trialDays() > 365 || policy.price() == null
                || policy.price().signum() < 0 || policy.price().stripTrailingZeros().scale() > 2
                || policy.price().compareTo(new BigDecimal("833333333.33")) > 0
                || policy.discountPercent() < 0 || policy.discountPercent() > 100) {
            throw new BusinessException("请检查免费天数、收费金额和折后百分比");
        }
        db.update("""
                INSERT INTO t_access_policy (scope_id, audience, payment_required, trial_days, price, discount_percent)
                VALUES (?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE
                    payment_required = VALUES(payment_required), trial_days = VALUES(trial_days),
                    price = VALUES(price), discount_percent = VALUES(discount_percent)
                """, scope, audience, policy.paymentRequired(), policy.trialDays(), policy.price(), policy.discountPercent());
    }

    public List<Target> targets(String audience, String query) {
        entitlements.requirePlatform();
        long scope = entitlements.scopeFor(audience);
        String like = "%" + (query == null ? "" : query.trim()) + "%";
        List<RawTarget> found;
        if ("INSTITUTION".equals(audience)) {
            found = db.query("""
                    SELECT t.id, t.tenant_name AS name, x.target_id IS NOT NULL AS exempt
                    FROM t_tenant t LEFT JOIN t_access_exemption x ON x.audience = 'INSTITUTION' AND x.target_id = t.id
                    WHERE t.deleted = 0 AND t.tenant_name LIKE ? ORDER BY t.tenant_name, t.id LIMIT 100
                    """, (rs, n) -> new RawTarget(rs.getString("id"), rs.getString("name"), rs.getBoolean("exempt"), 0), like);
        } else {
            found = db.query("""
                    SELECT u.id, u.user_name AS name, x.target_id IS NOT NULL AS exempt, COALESCE(u.tenant_id, 0) AS scope
                    FROM t_user u LEFT JOIN t_access_exemption x ON x.audience = u.role AND x.target_id = u.id
                    WHERE u.deleted = 0 AND u.role = ? AND (? = 0 OR u.tenant_id = ?)
                        AND u.user_name LIKE ? ORDER BY u.user_name, u.id LIMIT 100
                    """, (rs, n) -> new RawTarget(rs.getString("id"), rs.getString("name"), rs.getBoolean("exempt"),
                    rs.getLong("scope")), audience, scope, scope, like);
        }
        var policies = new java.util.HashMap<Long, Policy>();
        return found.stream().map(target -> {
            Policy rule = policies.computeIfAbsent(target.scope(), key -> entitlements.policy(key, audience));
            BigDecimal monthly = target.exempt() || !rule.paymentRequired() ? BigDecimal.ZERO : entitlements.effectivePrice(rule);
            return new Target(target.id(), target.name(), target.exempt(), monthly,
                    monthly.signum() > 0 ? RechargeService.plans(db, target.scope(), audience, monthly) : List.of());
        }).toList();
    }

    public void setExempt(String audience, Long id, boolean value) {
        entitlements.requirePlatform();
        long tenant = entitlements.verifyTarget(audience, id, false);
        if ("STUDENT".equals(audience) && entitlements.managementScope() != 0
                && !"LEGACY".equals(cooperation.mode(tenant))) {
            throw new BusinessException("合作机构学生的会员权益由合作模式管理");
        }
        if (value) db.update("""
                INSERT INTO t_access_exemption (audience, target_id) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE target_id = VALUES(target_id)
                """, audience, id);
        else db.update("DELETE FROM t_access_exemption WHERE audience = ? AND target_id = ?", audience, id);
    }

    public record Member(String id, String name, String role, String state, String source, LocalDate validUntil,
                         boolean usable, String reason) {}

    public record MemberOrganization(Long id, String name, int status, LocalDate subscriptionUntil) {}

    public record MemberOverview(MemberOrganization organization, List<Member> members) {}

    /** 与 access() 同序的总判定结果。 */
    record Verdict(boolean usable, String reason, LocalDate until) {}

    public MemberOverview members(Long requestedTenant, String query) {
        return memberViews.members(requestedTenant, query);
    }

    Verdict verdict(String role, String mode, boolean independent, boolean orgDisabled, boolean orgLapsed,
                    Verdict orgAccess, boolean exempt, Policy policy, LocalDateTime created,
                    LocalDate paidUntil, LocalDate trialUntil, LocalDate grantUntil, LocalDate today) {
        return memberViews.verdict(role, mode, independent, orgDisabled, orgLapsed, orgAccess, exempt, policy,
                created, paidUntil, trialUntil, grantUntil, today);
    }

    public record TrialGrant(String audience, String targetId, String targetName, LocalDate expiresAt) {}

    public List<TrialGrant> trialGrants() {
        return paymentLedger.trialGrants();
    }

    @Transactional
    public void grantTrial(String audience, Long id, LocalDate expiresAt) {
        paymentLedger.grantTrial(audience, id, expiresAt);
    }

    @Transactional
    public void revokeTrial(String audience, Long id) {
        paymentLedger.revokeTrial(audience, id);
    }

    @Transactional
    public void recordPayment(String audience, Long id, PaymentCommand command) {
        paymentLedger.recordPayment(audience, id, command);
    }

    Policy rechargePolicy(RechargeService.Target target) {
        return entitlements.policy(target.scope(), target.audience());
    }

    BigDecimal rechargePrice(RechargeService.Target target, Policy rule) {
        return rule.paymentRequired() && !entitlements.exempt(target.audience(), target.id())
                ? entitlements.effectivePrice(rule) : BigDecimal.ZERO;
    }

    void lockRechargeTarget(RechargeService.Target target) {
        paymentLedger.lockRechargeTarget(target);
    }

    void claimReceipt(String reference) {
        paymentLedger.claimReceipt(reference);
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months, String reference) {
        paymentLedger.appendPayment(audience, id, tenant, amount, days, months, reference);
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months,
                       String reference, boolean debitWallet) {
        paymentLedger.appendPayment(audience, id, tenant, amount, days, months, reference, debitWallet);
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months,
                       String reference, boolean debitWallet, String packageJson) {
        paymentLedger.appendPayment(audience, id, tenant, amount, days, months, reference, debitWallet, packageJson);
    }

    public List<Payment> payments() {
        return paymentLedger.payments();
    }

    long scopeFor(String audience) {
        return entitlements.scopeFor(audience);
    }

    BigDecimal effectivePrice(Policy policy) {
        return entitlements.effectivePrice(policy);
    }

    private record RawTarget(String id, String name, boolean exempt, long scope) {}
}
