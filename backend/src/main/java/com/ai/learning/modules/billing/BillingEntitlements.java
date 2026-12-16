package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 会员权益判定、收费规则读取与收费对象校验。 */
@Component
@RequiredArgsConstructor
class BillingEntitlements {
    private static final List<String> AUDIENCES = List.of("TEACHER", "STUDENT", "INSTITUTION");
    private final JdbcTemplate db;
    private final CooperationService cooperation;

    long managementScope() {
        String role = String.valueOf(TenantContext.getTenantName());
        if ("SUPER_ADMIN".equals(role)) return 0;
        if (List.of("ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN").contains(role)
                && TenantContext.getTenantId() != null && TenantContext.getTenantId() > 0) {
            return TenantContext.getTenantId();
        }
        throw new BusinessException("仅管理员可管理收费");
    }

    Long currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Long user) return user;
        throw new BusinessException("请先登录");
    }

    void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理收费");
    }

    BillingService.Access access(Long id, Long tenant, String role) {
        if (id == null) return new BillingService.Access(false, "请先登录", null);
        var account = db.query("""
                SELECT role, tenant_id, status, create_time, user_type FROM t_user WHERE id = ? AND deleted = 0
                """, (rs, n) -> new Account(rs.getString("role"), rs.getObject("tenant_id", Long.class),
                rs.getInt("status"), rs.getObject("create_time", LocalDateTime.class), rs.getString("user_type")), id)
                .stream().findFirst().orElse(null);
        if (account == null || account.status() != 1 || !Objects.equals(account.role(), role)
                || !Objects.equals(account.tenant(), tenant)) return new BillingService.Access(false, "账号已禁用或登录信息已变更", null);
        if ("SUPER_ADMIN".equals(role)) return new BillingService.Access(true, "平台管理员", null);
        String mode = cooperation.mode(tenant);
        boolean managedStudent = "STUDENT".equals(role) && !"LEGACY".equals(mode);
        LocalDate today = LocalDate.now();
        // A valid individual payment survives an institution's subscription lapse or a platform price change.
        LocalDate individualPaidUntil = ("STUDENT".equals(role) || "TEACHER".equals(role))
                ? activePaymentEnd(role, id, today) : null;
        if (tenant != null && tenant > 0 && (account.type() == null || !account.type().startsWith("INDEPENDENT_"))) {
            var org = db.query("""
                    SELECT create_time, status FROM t_tenant WHERE id = ? AND deleted = 0
                    """, (rs, n) -> new Organization(rs.getObject("create_time", LocalDateTime.class), rs.getInt("status")), tenant)
                    .stream().findFirst().orElse(null);
            if (org == null || (org.status() != 1 && org.status() != 2))
                return new BillingService.Access(false, "机构账号已禁用", null);
            if (org.status() == 2 && activePaymentEnd("INSTITUTION", tenant, today) == null)
                return historyOnly("机构订阅已到期，请联系机构管理员");
            if (!"DEEP".equals(mode) && !managedStudent && individualPaidUntil == null) {
                BillingService.Access result = entitlement("INSTITUTION", tenant, 0, org.created(), "机构订阅已到期，请联系机构管理员");
                if (!result.allowed()) return result;
            }
        }
        if (managedStudent) {
            LocalDate grant = cooperation.activeStudentGrant(id, today);
            if (grant != null || individualPaidUntil != null) {
                LocalDate until = cooperation.latestStudentEnd(id);
                return new BillingService.Access(true, "会员有效", until);
            }
        }
        if (individualPaidUntil != null) return new BillingService.Access(true, "会员有效", individualPaidUntil);
        if (managedStudent && "DEEP".equals(mode)) {
            BillingService.Access previous = entitlement(role, id, tenant, account.created(), "请联系机构开通会员");
            return previous.allowed() && !"免费使用".equals(previous.reason()) ? previous : historyOnly("请联系机构开通会员");
        }
        if (managedStudent && "GENERAL".equals(mode)) {
            return entitlement(role, id, 0, account.created(), "账号未缴费或使用期已到期");
        }
        if (AUDIENCES.contains(role) && !"INSTITUTION".equals(role)) {
            return entitlement(role, id, tenant == null ? 0 : tenant, account.created(), "账号未缴费或使用期已到期，请联系管理员");
        }
        return new BillingService.Access(true, "可使用", null);
    }

    BillingService.Access entitlement(String audience, long id, long scope, LocalDateTime created, String blocked) {
        LocalDate temporaryTrial = db.queryForObject("""
                SELECT MAX(DATE(expires_at)) FROM t_access_trial_grant
                WHERE audience = ? AND target_id = ? AND expires_at > CURRENT_TIMESTAMP
                """, LocalDate.class, audience, id);
        if (temporaryTrial != null) return new BillingService.Access(true, "临时试用", temporaryTrial);
        BillingService.Policy policy = policy(scope, audience);
        if (!policy.paymentRequired() || effectivePrice(policy).signum() == 0
                || exempt(audience, id)) return new BillingService.Access(true, "免费使用", null);
        LocalDate today = LocalDate.now();
        LocalDate paymentUntil = activePaymentEnd(audience, id, today);
        if (paymentUntil != null) return new BillingService.Access(true, "已缴费", paymentUntil);
        LocalDate trialUntil = created == null ? null : created.toLocalDate().plusDays(policy.trialDays() - 1L);
        return policy.trialDays() > 0 && trialUntil != null && !today.isAfter(trialUntil)
                ? new BillingService.Access(true, "免费试用", trialUntil) : historyOnly(blocked);
    }

    boolean hasPurchasedStudentAccess(long student, Long tenant) {
        LocalDate today = LocalDate.now();
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM t_access_payment
                    WHERE audience='STUDENT' AND target_id=? AND amount>0 AND valid_from<=? AND valid_until>=?)
                    OR EXISTS (SELECT 1 FROM t_student_month_grant
                    WHERE student_id=? AND tenant_id <=> ? AND months>0 AND valid_from<=? AND valid_until>=?)
                """, Boolean.class, student, today, today, student, tenant, today, today));
    }

    LocalDate activePaymentEnd(String audience, long id, LocalDate today) {
        return db.queryForObject("""
                SELECT MAX(valid_until) FROM t_access_payment
                WHERE audience = ? AND target_id = ? AND valid_from <= ? AND valid_until >= ?
                """, LocalDate.class, audience, id, today, today);
    }

    long verifyTarget(String audience, Long id, boolean lock) {
        long scope = scopeFor(audience);
        if ("INSTITUTION".equals(audience)) {
            if (!db.queryForList("SELECT id FROM t_tenant WHERE id = ? AND deleted = 0" + (lock ? " FOR UPDATE" : ""),
                    Long.class, id).isEmpty()) return 0;
        } else {
            var tenant = db.queryForList("""
                    SELECT COALESCE(tenant_id, 0) FROM t_user WHERE id = ? AND role = ? AND deleted = 0
                    AND (? = 0 OR tenant_id = ?)
                    """ + (lock ? " FOR UPDATE" : ""), Long.class, id, audience, scope, scope);
            if (!tenant.isEmpty()) return tenant.get(0);
        }
        throw new BusinessException("收费对象不在当前管理范围");
    }

    long scopeFor(String audience) {
        if (!AUDIENCES.contains(audience)) throw new BusinessException("无效的收费对象");
        long scope = managementScope();
        if ("INSTITUTION".equals(audience) && scope != 0) throw new BusinessException("机构收费由平台管理员管理");
        return scope;
    }

    BillingService.Policy policy(long scope, String audience) {
        return db.query("""
                SELECT payment_required, trial_days, price, discount_percent FROM t_access_policy
                WHERE audience = ? AND scope_id IN (0, ?) ORDER BY scope_id DESC LIMIT 1
                """, (rs, n) -> new BillingService.Policy(rs.getBoolean(1), rs.getInt(2), rs.getBigDecimal(3), rs.getInt(4)),
                audience, scope)
                .stream().findFirst().orElse(new BillingService.Policy(false, 0, BigDecimal.ZERO, 100));
    }

    BigDecimal effectivePrice(BillingService.Policy policy) {
        return policy.price().multiply(BigDecimal.valueOf(policy.discountPercent()))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    boolean exempt(String audience, long id) {
        return db.queryForObject("SELECT COUNT(*) FROM t_access_exemption WHERE audience = ? AND target_id = ?",
                Long.class, audience, id) > 0;
    }

    private static BillingService.Access historyOnly(String reason) {
        return new BillingService.Access(false, reason, null, true);
    }

    private record Account(String role, Long tenant, int status, LocalDateTime created, String type) {}
    private record Organization(LocalDateTime created, int status) {}
}
