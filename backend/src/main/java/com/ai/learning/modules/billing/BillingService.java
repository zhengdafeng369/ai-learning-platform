package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class BillingService {
    private static final List<String> AUDIENCES = List.of("TEACHER", "STUDENT", "INSTITUTION");
    private final JdbcTemplate db;
    private final InstitutionWallet wallet;
    private final CooperationService cooperation;

    public record Policy(boolean paymentRequired, int trialDays, BigDecimal price, int discountPercent) {}
    public record Access(boolean allowed, String reason, LocalDate validUntil, boolean canViewHistory) {
        public Access(boolean allowed, String reason, LocalDate validUntil) {
            this(allowed, reason, validUntil, allowed);
        }
    }

    private static Access historyOnly(String reason) {
        return new Access(false, reason, null, true);
    }
    public record Target(String id, String name, boolean exempt, BigDecimal paymentAmount, List<RechargeService.Plan> plans) {}
    public record Payment(String id, String audience, String targetId, String targetName, BigDecimal amount,
                          LocalDate from, LocalDate until, String reference, LocalDateTime createdAt) {}
    public record PaymentCommand(String reference, Integer months) {}

    public long managementScope() {
        String role = String.valueOf(TenantContext.getTenantName());
        if ("SUPER_ADMIN".equals(role)) return 0;
        if (List.of("ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN").contains(role)
                && TenantContext.getTenantId() != null && TenantContext.getTenantId() > 0) {
            return TenantContext.getTenantId();
        }
        throw new BusinessException("仅管理员可管理收费");
    }

    public Long currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Long user) return user;
        throw new BusinessException("请先登录");
    }

    public Access access(Long id, Long tenant, String role) {
        if (id == null) return new Access(false, "请先登录", null);
        var account = db.query("""
                SELECT role, tenant_id, status, create_time, user_type FROM t_user WHERE id = ? AND deleted = 0
                """, (rs, n) -> new Account(rs.getString("role"), rs.getObject("tenant_id", Long.class),
                rs.getInt("status"), rs.getObject("create_time", LocalDateTime.class), rs.getString("user_type")), id)
                .stream().findFirst().orElse(null);
        if (account == null || account.status() != 1 || !Objects.equals(account.role(), role)
                || !Objects.equals(account.tenant(), tenant)) return new Access(false, "账号已禁用或登录信息已变更", null);
        if ("SUPER_ADMIN".equals(role)) return new Access(true, "平台管理员", null);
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
                return new Access(false, "机构账号已禁用", null);
            if (org.status() == 2 && activePaymentEnd("INSTITUTION", tenant, today) == null)
                return historyOnly("机构订阅已到期，请联系机构管理员");
            if (!"DEEP".equals(mode) && !managedStudent && individualPaidUntil == null) {
                Access result = entitlement("INSTITUTION", tenant, 0, org.created(), "机构订阅已到期，请联系机构管理员");
                if (!result.allowed()) return result;
            }
        }
        if (managedStudent) {
            LocalDate grant = cooperation.activeStudentGrant(id, today);
            if (grant != null || individualPaidUntil != null) {
                LocalDate until = cooperation.latestStudentEnd(id);
                return new Access(true, "会员有效", until);
            }
        }
        if (individualPaidUntil != null) return new Access(true, "会员有效", individualPaidUntil);
        if (managedStudent && "DEEP".equals(mode)) {
            Access previous = entitlement(role, id, tenant, account.created(), "请联系机构开通会员");
            return previous.allowed() && !"免费使用".equals(previous.reason()) ? previous : historyOnly("请联系机构开通会员");
        }
        if (managedStudent && "GENERAL".equals(mode)) {
            return entitlement(role, id, 0, account.created(), "账号未缴费或使用期已到期");
        }
        if (AUDIENCES.contains(role) && !"INSTITUTION".equals(role)) {
            return entitlement(role, id, tenant == null ? 0 : tenant, account.created(), "账号未缴费或使用期已到期，请联系管理员");
        }
        return new Access(true, "可使用", null);
    }

    private Access entitlement(String audience, long id, long scope, LocalDateTime created, String blocked) {
        LocalDate temporaryTrial = db.queryForObject("""
                SELECT MAX(DATE(expires_at)) FROM t_access_trial_grant
                WHERE audience = ? AND target_id = ? AND expires_at > CURRENT_TIMESTAMP
                """, LocalDate.class, audience, id);
        if (temporaryTrial != null) return new Access(true, "临时试用", temporaryTrial);
        Policy policy = policy(scope, audience);
        if (!policy.paymentRequired() || effectivePrice(policy).signum() == 0
                || exempt(audience, id)) return new Access(true, "免费使用", null);
        LocalDate today = LocalDate.now();
        LocalDate paymentUntil = activePaymentEnd(audience, id, today);
        if (paymentUntil != null) return new Access(true, "已缴费", paymentUntil);
        LocalDate trialUntil = created == null ? null : created.toLocalDate().plusDays(policy.trialDays() - 1L);
        return policy.trialDays() > 0 && trialUntil != null && !today.isAfter(trialUntil)
                ? new Access(true, "免费试用", trialUntil) : historyOnly(blocked);
    }

    public boolean hasPurchasedStudentAccess(long student, Long tenant) {
        LocalDate today = LocalDate.now();
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM t_access_payment
                    WHERE audience='STUDENT' AND target_id=? AND amount>0 AND valid_from<=? AND valid_until>=?)
                    OR EXISTS (SELECT 1 FROM t_student_month_grant
                    WHERE student_id=? AND tenant_id <=> ? AND months>0 AND valid_from<=? AND valid_until>=?)
                """, Boolean.class, student, today, today, student, tenant, today, today));
    }

    private LocalDate activePaymentEnd(String audience, long id, LocalDate today) {
        return db.queryForObject("""
                SELECT MAX(valid_until) FROM t_access_payment
                WHERE audience = ? AND target_id = ? AND valid_from <= ? AND valid_until >= ?
                """, LocalDate.class, audience, id, today, today);
    }

    public Policy managedPolicy(String audience) {
        requirePlatform();
        return policy(scopeFor(audience), audience);
    }

    public void savePolicy(String audience, Policy policy) {
        requirePlatform();
        long scope = scopeFor(audience);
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
        requirePlatform();
        long scope = scopeFor(audience);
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
            Policy rule = policies.computeIfAbsent(target.scope(), key -> policy(key, audience));
            BigDecimal monthly = target.exempt() || !rule.paymentRequired() ? BigDecimal.ZERO : effectivePrice(rule);
            return new Target(target.id(), target.name(), target.exempt(), monthly,
                    monthly.signum() > 0 ? RechargeService.plans(db, target.scope(), audience, monthly) : List.of());
        }).toList();
    }

    public void setExempt(String audience, Long id, boolean value) {
        requirePlatform();
        long tenant = verifyTarget(audience, id, false);
        if ("STUDENT".equals(audience) && managementScope() != 0 && !"LEGACY".equals(cooperation.mode(tenant))) {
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

    private record RawMember(String id, String name, String role, String userType, LocalDateTime created,
                             LocalDate paidUntil, LocalDate trialUntil, boolean exempt, LocalDate grantUntil) {}

    private record RawOrganization(Long id, String name, int status, LocalDateTime created) {}

    /** 与 access() 同序的总判定结果。 */
    record Verdict(boolean usable, String reason, LocalDate until) {}

    /**
     * 只读概览：机构管理员看本机构成员，平台管理员需显式指定机构。
     * usable 与 access() 走同一套判定顺序，state/source 仅用于展示。
     */
    public MemberOverview members(Long requestedTenant, String query) {
        long resolved = managementScope();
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
        LocalDate subscriptionUntil = activePaymentEnd("INSTITUTION", tenant, today);
        MemberOrganization organization = new MemberOrganization(raw.id(), raw.name(), raw.status(), subscriptionUntil);
        String mode = cooperation.mode(tenant);
        boolean orgDisabled = raw.status() != 1 && raw.status() != 2;
        boolean orgLapsed = raw.status() == 2 && subscriptionUntil == null;
        Verdict orgAccess = orgDisabled
                ? new Verdict(false, "机构账号已禁用", null)
                : toVerdict(entitlement("INSTITUTION", tenant, 0, raw.created(), "机构订阅已到期，请联系机构管理员"));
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
        var policies = new java.util.HashMap<String, Policy>();
        List<Member> members = found.stream().map(row -> {
            boolean managed = "STUDENT".equals(row.role()) && !"LEGACY".equals(mode);
            boolean independent = row.userType() != null && row.userType().startsWith("INDEPENDENT_");
            long policyScope = "GENERAL".equals(mode) && managed ? 0 : tenant;
            Policy rule = policies.computeIfAbsent(policyScope + "|" + row.role(),
                    key -> policy(policyScope, row.role()));
            Verdict verdict = verdict(row.role(), mode, independent, orgDisabled, orgLapsed, orgAccess,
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
            } else if (row.exempt() || !rule.paymentRequired() || effectivePrice(rule).signum() == 0) {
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
            return new Member(row.id(), row.name(), row.role(), state, shownSource, until,
                    verdict.usable(), verdict.reason());
        }).toList();
        return new MemberOverview(organization, members);
    }

    /**
     * 总判定，顺序与 access() 对齐：机构禁用/订阅 → 机构订阅约束 → 个人缴费或机构开通
     * → 临时试用 → 免收费 → 建号试用期 → 深度合作必须机构开通 → 其余过期。
     */
    Verdict verdict(String role, String mode, boolean independent, boolean orgDisabled, boolean orgLapsed,
                    Verdict orgAccess, boolean exempt, Policy policy, LocalDateTime created,
                    LocalDate paidUntil, LocalDate trialUntil, LocalDate grantUntil, LocalDate today) {
        if (!independent) {
            if (orgDisabled) return new Verdict(false, "机构账号已禁用", null);
            if (orgLapsed) return new Verdict(false, "机构订阅已到期", null);
        }
        boolean managed = "STUDENT".equals(role) && !"LEGACY".equals(mode);
        LocalDate paid = paidUntil;
        if (grantUntil != null && (paid == null || grantUntil.isAfter(paid))) paid = grantUntil;
        if (!independent && !"DEEP".equals(mode) && !managed && paidUntil == null && !orgAccess.usable())
            return new Verdict(false, orgAccess.reason(), null);
        if (paid != null) return new Verdict(true, "会员有效", paid);
        if (trialUntil != null) return new Verdict(true, "临时试用", trialUntil);
        boolean free = exempt || !policy.paymentRequired() || effectivePrice(policy).signum() == 0;
        if (free) return "DEEP".equals(mode) && managed
                ? new Verdict(false, "请联系机构开通会员", null)
                : new Verdict(true, "免费使用", null);
        LocalDate trialEnd = created == null ? null : created.toLocalDate().plusDays(policy.trialDays() - 1L);
        if (policy.trialDays() > 0 && trialEnd != null && !today.isAfter(trialEnd))
            return new Verdict(true, "免费试用", trialEnd);
        if ("DEEP".equals(mode) && managed) return new Verdict(false, "请联系机构开通会员", null);
        return new Verdict(false, "账号未缴费或使用期已到期，请联系管理员", null);
    }

    private static Verdict toVerdict(Access access) {
        return new Verdict(access.allowed(), access.reason(), access.validUntil());
    }

    public record TrialGrant(String audience, String targetId, String targetName, LocalDate expiresAt) {}

    /** 当前有效的平台临时试用；与收费规则里的「新用户试用」相互独立，判定时优先命中。 */
    public List<TrialGrant> trialGrants() {
        requirePlatform();
        return db.query("""
                SELECT g.audience, g.target_id, g.expires_at,
                       COALESCE(u.user_name, t.tenant_name, '') AS target_name
                FROM t_access_trial_grant g
                LEFT JOIN t_user u ON g.audience <> 'INSTITUTION' AND u.id = g.target_id
                LEFT JOIN t_tenant t ON g.audience = 'INSTITUTION' AND t.id = g.target_id
                WHERE g.expires_at > NOW()
                ORDER BY g.expires_at, g.audience, g.target_id LIMIT 100
                """, (rs, n) -> new TrialGrant(rs.getString("audience"), rs.getString("target_id"),
                rs.getString("target_name"), rs.getObject("expires_at", LocalDateTime.class).toLocalDate()));
    }

    /** 发放或顺延临时试用：到期日当天仍然有效，最长一年；同一对象重复发放覆盖原到期日。 */
    @Transactional
    public void grantTrial(String audience, Long id, LocalDate expiresAt) {
        requirePlatform();
        LocalDate today = LocalDate.now();
        if (expiresAt == null || expiresAt.isBefore(today) || expiresAt.isAfter(today.plusDays(365))) {
            throw new BusinessException("请选择今天起一年内的试用到期日");
        }
        verifyTarget(audience, id, false);
        db.update("""
                INSERT INTO t_access_trial_grant (audience, target_id, expires_at) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE expires_at = VALUES(expires_at)
                """, audience, id, expiresAt.atTime(23, 59, 59));
    }

    /** 撤销临时试用：到期前收回免收费，账号立即回到按收费规则判定。 */
    @Transactional
    public void revokeTrial(String audience, Long id) {
        requirePlatform();
        db.update("DELETE FROM t_access_trial_grant WHERE audience = ? AND target_id = ?", audience, id);
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理收费");
    }

    @Transactional
    public void recordPayment(String audience, Long id, PaymentCommand command) {
        requirePlatform();
        long tenant = verifyTarget(audience, id, true);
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
        Policy rule = policy(tenant, audience);
        BigDecimal amount = effectivePrice(rule);
        if (!rule.paymentRequired() || amount.signum() == 0 || exempt(audience, id)) {
            throw new BusinessException("该对象当前免费，无需登记缴费");
        }
        RechargeService.Plan plan = RechargeService.plans(db, tenant, audience, amount).stream()
                .filter(item -> item.months() == command.months()).findFirst()
                .orElseThrow(() -> new BusinessException("该收费对象的套餐尚未发布"));
        appendPayment(audience, id, tenant, plan.amount(), 0, command.months(), command.reference().trim(), true,
                RechargeCatalog.encode(plan.benefits()));
    }

    Policy rechargePolicy(RechargeService.Target target) {
        return policy(target.scope(), target.audience());
    }

    BigDecimal rechargePrice(RechargeService.Target target, Policy rule) {
        return rule.paymentRequired() && !exempt(target.audience(), target.id())
                ? effectivePrice(rule) : BigDecimal.ZERO;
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
                reference, currentUser(), packageJson);
    }

    public List<Payment> payments() {
        requirePlatform();
        long scope = managementScope();
        return db.query("""
                SELECT p.*, COALESCE(u.user_name, t.tenant_name, '') AS target_name
                FROM t_access_payment p
                LEFT JOIN t_user u ON p.audience <> 'INSTITUTION' AND u.id = p.target_id
                LEFT JOIN t_tenant t ON p.audience = 'INSTITUTION' AND t.id = p.target_id
                WHERE (? = 0 OR p.tenant_id = ?) ORDER BY p.id DESC LIMIT 200
                """, (rs, n) -> new Payment(rs.getString("id"), rs.getString("audience"), rs.getString("target_id"),
                rs.getString("target_name"), rs.getBigDecimal("amount"), rs.getObject("valid_from", LocalDate.class),
                rs.getObject("valid_until", LocalDate.class), rs.getString("reference"),
                rs.getObject("created_at", LocalDateTime.class)), scope, scope);
    }

    private long verifyTarget(String audience, Long id, boolean lock) {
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

    private Policy policy(long scope, String audience) {
        return db.query("""
                SELECT payment_required, trial_days, price, discount_percent FROM t_access_policy
                WHERE audience = ? AND scope_id IN (0, ?) ORDER BY scope_id DESC LIMIT 1
                """, (rs, n) -> new Policy(rs.getBoolean(1), rs.getInt(2), rs.getBigDecimal(3), rs.getInt(4)), audience, scope)
                .stream().findFirst().orElse(new Policy(false, 0, BigDecimal.ZERO, 100));
    }

    BigDecimal effectivePrice(Policy policy) {
        return policy.price().multiply(BigDecimal.valueOf(policy.discountPercent()))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private boolean exempt(String audience, long id) {
        return db.queryForObject("SELECT COUNT(*) FROM t_access_exemption WHERE audience = ? AND target_id = ?",
                Long.class, audience, id) > 0;
    }

    private record RawTarget(String id, String name, boolean exempt, long scope) {}
    private record Account(String role, Long tenant, int status, LocalDateTime created, String type) {}
    private record Organization(LocalDateTime created, int status) {}
}
