package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;

/** 机构成员会员概览与总判定，判定顺序与 access() 对齐。 */
@Component
@RequiredArgsConstructor
class BillingMembers {

    private final JdbcTemplate db;
    private final CooperationService cooperation;
    private final BillingEntitlements entitlements;

    /**
     * 只读概览：机构管理员看本机构成员，平台管理员需显式指定机构。
     * usable 与 access() 走同一套判定顺序，state/source 仅用于展示。
     */
    BillingService.MemberOverview members(Long requestedTenant, String query) {
        long resolved = entitlements.managementScope();
        if (resolved == 0) {
            if (requestedTenant == null || requestedTenant <= 0) throw new BusinessException("请指定机构");
            resolved = requestedTenant;
        }
        final long tenant = resolved;
        var raw = db.query("""
                SELECT id, tenant_name, status, create_time FROM t_tenant WHERE id = ? AND deleted = 0
                """, (rs, n) -> new RawOrganization(rs.getLong(1), rs.getString(2), rs.getInt(3),
                rs.getObject("create_time", LocalDateTime.class)), tenant)
                .stream().findFirst().orElseThrow(() -> new BusinessException("机构不存在"));
        LocalDate today = LocalDate.now();
        LocalDate subscriptionUntil = entitlements.activePaymentEnd("INSTITUTION", tenant, today);
        BillingService.MemberOrganization organization = new BillingService.MemberOrganization(
                raw.id(), raw.name(), raw.status(), subscriptionUntil);
        String mode = cooperation.mode(tenant);
        boolean orgDisabled = raw.status() != 1 && raw.status() != 2;
        boolean orgLapsed = raw.status() == 2 && subscriptionUntil == null;
        BillingService.Verdict orgAccess = orgDisabled
                ? new BillingService.Verdict(false, "机构账号已禁用", null)
                : toVerdict(entitlements.entitlement("INSTITUTION", tenant, 0, raw.created(), "机构订阅已到期，请联系机构管理员"));
        String like = "%" + (query == null ? "" : query.trim()) + "%";
        var found = db.query("""
                SELECT u.id, u.user_name, u.role, u.user_type, u.create_time,
                       p.end_date AS paid_until, g.end_date AS trial_until,
                       x.target_id IS NOT NULL AS exempt, m.end_date AS grant_until
                FROM t_user u
                LEFT JOIN (SELECT audience, target_id, MAX(valid_until) AS end_date FROM t_access_payment
                           WHERE valid_until >= CURDATE() GROUP BY audience, target_id) p
                       ON p.audience = u.role AND p.target_id = u.id
                LEFT JOIN (SELECT audience, target_id, MAX(DATE(expires_at)) AS end_date FROM t_access_trial_grant
                           WHERE expires_at > NOW() GROUP BY audience, target_id) g
                       ON g.audience = u.role AND g.target_id = u.id
                LEFT JOIN t_access_exemption x ON x.audience = u.role AND x.target_id = u.id
                LEFT JOIN (SELECT student_id, MAX(valid_until) AS end_date FROM t_student_month_grant
                           WHERE tenant_id = ? AND valid_until >= CURDATE() GROUP BY student_id) m
                       ON m.student_id = u.id
                WHERE u.deleted = 0 AND u.status = 1 AND u.tenant_id = ? AND u.role IN ('STUDENT', 'TEACHER')
                  AND u.user_name LIKE ?
                ORDER BY u.role, u.user_name, u.id LIMIT 200
                """, (rs, n) -> new RawMember(rs.getString("id"), rs.getString("user_name"), rs.getString("role"),
                rs.getString("user_type"), rs.getObject("create_time", LocalDateTime.class),
                rs.getObject("paid_until", LocalDate.class), rs.getObject("trial_until", LocalDate.class),
                rs.getBoolean("exempt"), rs.getObject("grant_until", LocalDate.class)), tenant, tenant, like);
        var policies = new HashMap<String, BillingService.Policy>();
        List<BillingService.Member> members = found.stream().map(row -> {
            boolean managed = "STUDENT".equals(row.role()) && !"LEGACY".equals(mode);
            boolean independent = row.userType() != null && row.userType().startsWith("INDEPENDENT_");
            long policyScope = "GENERAL".equals(mode) && managed ? 0 : tenant;
            BillingService.Policy rule = policies.computeIfAbsent(policyScope + "|" + row.role(),
                    key -> entitlements.policy(policyScope, row.role()));
            BillingService.Verdict verdict = verdict(row.role(), mode, independent, orgDisabled, orgLapsed, orgAccess,
                    row.exempt(), rule, row.created(), row.paidUntil(), row.trialUntil(), row.grantUntil(), today);
            LocalDate paid = row.paidUntil();
            String source = "个人缴费";
            if (row.grantUntil() != null && (paid == null || row.grantUntil().isAfter(paid))) {
                paid = row.grantUntil();
                source = "机构开通";
            }
            LocalDate trialEnd = row.created() == null ? null
                    : row.created().toLocalDate().plusDays(rule.trialDays() - 1L);
            String state;
            String shownSource;
            LocalDate until;
            if (row.trialUntil() != null) {
                state = "trial";
                shownSource = "临时试用";
                until = row.trialUntil();
            } else if (row.exempt() || !rule.paymentRequired() || entitlements.effectivePrice(rule).signum() == 0) {
                state = "free";
                shownSource = row.exempt() ? "免收费" : "未启用收费";
                until = null;
            } else if (paid != null) {
                state = "paid";
                shownSource = source;
                until = paid;
            } else if (rule.trialDays() > 0 && trialEnd != null && !today.isAfter(trialEnd)) {
                state = "trial";
                shownSource = "新用户试用";
                until = trialEnd;
            } else {
                state = "expired";
                shownSource = "已过期";
                until = null;
            }
            return new BillingService.Member(row.id(), row.name(), row.role(), state, shownSource, until,
                    verdict.usable(), verdict.reason());
        }).toList();
        return new BillingService.MemberOverview(organization, members);
    }

    /**
     * 总判定，顺序与 access() 对齐：机构禁用/订阅 → 机构订阅约束 → 个人缴费或机构开通
     * → 临时试用 → 免收费 → 建号试用期 → 深度合作必须机构开通 → 其余过期。
     */
    BillingService.Verdict verdict(String role, String mode, boolean independent, boolean orgDisabled, boolean orgLapsed,
                                   BillingService.Verdict orgAccess, boolean exempt, BillingService.Policy policy,
                                   LocalDateTime created, LocalDate paidUntil, LocalDate trialUntil,
                                   LocalDate grantUntil, LocalDate today) {
        if (!independent) {
            if (orgDisabled) return new BillingService.Verdict(false, "机构账号已禁用", null);
            if (orgLapsed) return new BillingService.Verdict(false, "机构订阅已到期", null);
        }
        boolean managed = "STUDENT".equals(role) && !"LEGACY".equals(mode);
        LocalDate paid = paidUntil;
        if (grantUntil != null && (paid == null || grantUntil.isAfter(paid))) paid = grantUntil;
        if (!independent && !"DEEP".equals(mode) && !managed && paidUntil == null && !orgAccess.usable())
            return new BillingService.Verdict(false, orgAccess.reason(), null);
        if (paid != null) return new BillingService.Verdict(true, "会员有效", paid);
        if (trialUntil != null) return new BillingService.Verdict(true, "临时试用", trialUntil);
        boolean free = exempt || !policy.paymentRequired() || entitlements.effectivePrice(policy).signum() == 0;
        if (free) return "DEEP".equals(mode) && managed
                ? new BillingService.Verdict(false, "请联系机构开通会员", null)
                : new BillingService.Verdict(true, "免费使用", null);
        LocalDate trialEnd = created == null ? null : created.toLocalDate().plusDays(policy.trialDays() - 1L);
        if (policy.trialDays() > 0 && trialEnd != null && !today.isAfter(trialEnd))
            return new BillingService.Verdict(true, "免费试用", trialEnd);
        if ("DEEP".equals(mode) && managed) return new BillingService.Verdict(false, "请联系机构开通会员", null);
        return new BillingService.Verdict(false, "账号未缴费或使用期已到期，请联系管理员", null);
    }

    private static BillingService.Verdict toVerdict(BillingService.Access access) {
        return new BillingService.Verdict(access.allowed(), access.reason(), access.validUntil());
    }

    private record RawMember(String id, String name, String role, String userType, LocalDateTime created,
                             LocalDate paidUntil, LocalDate trialUntil, boolean exempt, LocalDate grantUntil) {}

    private record RawOrganization(Long id, String name, int status, LocalDateTime created) {}
}
