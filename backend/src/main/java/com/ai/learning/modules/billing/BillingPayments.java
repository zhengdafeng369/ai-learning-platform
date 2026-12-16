package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 到账登记、凭证校验与临时试用发放。事务边界保留在 BillingService。 */
@Component
@RequiredArgsConstructor
class BillingPayments {

    private final JdbcTemplate db;
    private final InstitutionWallet wallet;
    private final CooperationService cooperation;
    private final BillingEntitlements entitlements;

    /** 当前有效的平台临时试用；与收费规则里的「新用户试用」相互独立，判定时优先命中。 */
    List<BillingService.TrialGrant> trialGrants() {
        entitlements.requirePlatform();
        return db.query("""
                SELECT g.audience, g.target_id, g.expires_at,
                       COALESCE(u.user_name, t.tenant_name, '') AS target_name
                FROM t_access_trial_grant g
                LEFT JOIN t_user u ON g.audience <> 'INSTITUTION' AND u.id = g.target_id
                LEFT JOIN t_tenant t ON g.audience = 'INSTITUTION' AND t.id = g.target_id
                WHERE g.expires_at > NOW()
                ORDER BY g.expires_at, g.audience, g.target_id LIMIT 100
                """, (rs, n) -> new BillingService.TrialGrant(rs.getString("audience"), rs.getString("target_id"),
                rs.getString("target_name"), rs.getObject("expires_at", LocalDateTime.class).toLocalDate()));
    }

    /** 发放或顺延临时试用：到期日当天仍然有效，最长一年；同一对象重复发放覆盖原到期日。 */
    void grantTrial(String audience, Long id, LocalDate expiresAt) {
        entitlements.requirePlatform();
        LocalDate today = LocalDate.now();
        if (expiresAt == null || expiresAt.isBefore(today) || expiresAt.isAfter(today.plusDays(365))) {
            throw new BusinessException("请选择今天起一年内的试用到期日");
        }
        entitlements.verifyTarget(audience, id, false);
        db.update("""
                INSERT INTO t_access_trial_grant (audience, target_id, expires_at) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE expires_at = VALUES(expires_at)
                """, audience, id, expiresAt.atTime(23, 59, 59));
    }

    /** 撤销临时试用：到期前收回免收费，账号立即回到按收费规则判定。 */
    void revokeTrial(String audience, Long id) {
        entitlements.requirePlatform();
        db.update("DELETE FROM t_access_trial_grant WHERE audience = ? AND target_id = ?", audience, id);
    }

    void recordPayment(String audience, Long id, BillingService.PaymentCommand command) {
        entitlements.requirePlatform();
        long tenant = entitlements.verifyTarget(audience, id, true);
        if ("STUDENT".equals(audience) && !"LEGACY".equals(cooperation.mode(tenant))) {
            throw new BusinessException("合作机构学生请通过学生月数开通或平台审核");
        }
        if ("INSTITUTION".equals(audience) && "DEEP".equals(cooperation.mode(id))) {
            throw new BusinessException("深度合作机构免收机构服务费");
        }
        if (command.reference() == null || command.reference().isBlank() || command.reference().trim().length() > 100
                || command.months() == null || !RechargeService.MONTHS.contains(command.months())) {
            throw new BusinessException("请填写转账凭证号并选择缴费周期");
        }
        if (db.queryForObject("""
                SELECT COUNT(*) FROM t_access_payment WHERE audience = ? AND target_id = ? AND reference = ?
                """, Long.class, audience, id, command.reference().trim()) > 0) return;
        BillingService.Policy rule = entitlements.policy(tenant, audience);
        BigDecimal amount = entitlements.effectivePrice(rule);
        if (!rule.paymentRequired() || amount.signum() == 0 || entitlements.exempt(audience, id)) {
            throw new BusinessException("该对象当前免费，无需登记缴费");
        }
        RechargeService.Plan plan = RechargeService.plans(db, tenant, audience, amount).stream()
                .filter(item -> item.months() == command.months()).findFirst()
                .orElseThrow(() -> new BusinessException("该收费对象的套餐尚未发布"));
        appendPayment(audience, id, tenant, plan.amount(), 0, command.months(), command.reference().trim(), true,
                RechargeCatalog.encode(plan.benefits()));
    }

    void lockRechargeTarget(RechargeService.Target target) {
        String sql = "INSTITUTION".equals(target.audience())
                ? "SELECT id FROM t_tenant WHERE id=? AND status=1 AND deleted=0 FOR UPDATE"
                : """
                  SELECT u.id FROM t_user u WHERE u.id=? AND u.role=? AND COALESCE(u.tenant_id,0)=?
                      AND u.status=1 AND u.deleted=0
                      AND (LEFT(u.user_type, 12)='INDEPENDENT_' OR COALESCE(u.tenant_id,0)=0 OR EXISTS (
                          SELECT 1 FROM t_tenant t WHERE t.id=u.tenant_id AND t.status=1 AND t.deleted=0))
                  FOR UPDATE
                  """;
        Object[] args = "INSTITUTION".equals(target.audience()) ? new Object[]{target.id()}
                : new Object[]{target.id(), target.audience(), target.scope()};
        if (db.queryForList(sql, Long.class, args).isEmpty()) {
            throw new BusinessException("充值对象已停用或所属机构已变更");
        }
    }

    void claimReceipt(String reference) {
        if (db.queryForObject("SELECT COUNT(*) FROM t_access_payment WHERE reference=?", Long.class, reference) > 0) {
            throw new BusinessException("该凭证已入账");
        }
        try {
            db.update("INSERT INTO t_billing_receipt (reference) VALUES (?)", reference);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessException("该凭证已入账");
        }
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months, String reference) {
        appendPayment(audience, id, tenant, amount, days, months, reference, true);
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months,
                       String reference, boolean debitWallet) {
        appendPayment(audience, id, tenant, amount, days, months, reference, debitWallet, null);
    }

    void appendPayment(String audience, Long id, long tenant, BigDecimal amount, int days, Integer months,
                       String reference, boolean debitWallet, String packageJson) {
        claimReceipt(reference);
        if (debitWallet && "STUDENT".equals(audience)) wallet.debitForStudent(tenant, id, amount, reference);
        LocalDate today = LocalDate.now();
        LocalDate prior = db.queryForObject("""
                SELECT MAX(valid_until) FROM t_access_payment WHERE audience = ? AND target_id = ?
                """, LocalDate.class, audience, id);
        if ("STUDENT".equals(audience)) prior = cooperation.latestStudentEnd(id);
        LocalDate first = prior == null || prior.isBefore(today) ? today : prior.plusDays(1);
        LocalDate until = (months == null ? first.plusDays(days) : first.plusMonths(months)).minusDays(1);
        db.update("""
                INSERT INTO t_access_payment
                    (audience, target_id, tenant_id, amount, valid_from, valid_until, reference, recorded_by, package_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, audience, id, tenant, amount, first, until,
                reference, entitlements.currentUser(), packageJson);
    }

    List<BillingService.Payment> payments() {
        entitlements.requirePlatform();
        long scope = entitlements.managementScope();
        return db.query("""
                SELECT p.*, COALESCE(u.user_name, t.tenant_name, '') AS target_name
                FROM t_access_payment p
                LEFT JOIN t_user u ON p.audience <> 'INSTITUTION' AND u.id = p.target_id
                LEFT JOIN t_tenant t ON p.audience = 'INSTITUTION' AND t.id = p.target_id
                WHERE (? = 0 OR p.tenant_id = ?) ORDER BY p.id DESC LIMIT 200
                """, (rs, n) -> new BillingService.Payment(rs.getString("id"), rs.getString("audience"), rs.getString("target_id"),
                rs.getString("target_name"), rs.getBigDecimal("amount"), rs.getObject("valid_from", LocalDate.class),
                rs.getObject("valid_until", LocalDate.class), rs.getString("reference"),
                rs.getObject("created_at", LocalDateTime.class)), scope, scope);
    }
}
