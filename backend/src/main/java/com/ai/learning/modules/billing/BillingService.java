package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 会员收费门面：对外暴露权益判定、收费对象管理、缴费登记与账单查询。
 * <p>
 * 收费模式是「线下转账 + 人工审核 + 到期即拦截」：机构或个人先转账，平台管理员在后台登记凭证号入账，
 * 权益到期后由 {@code JwtAuthenticationFilter} 在请求入口统一拦截并返回 402（历史数据仍可查看）。
 * <p>
 * 收费对象只有 STUDENT、TEACHER、INSTITUTION 三类；机构合作模式分 LEGACY / GENERAL / DEEP，
 * 其中 DEEP 机构免收订阅费，学生权益按学生月数结算，因此学生/机构的可收费性随模式变化，
 * 不要在这里按角色写死。所有管理接口都要求超级管理员，服务层用 {@code requirePlatform()} 兜底。
 * <p>
 * 本类只做编排与事务边界，具体判定在 {@code BillingEntitlements}、成员视图在 {@code BillingMembers}、
 * 到账与发放记录在 {@code BillingPayments}；权益发放的唯一事实表是 {@code t_access_payment}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingService {
    private final JdbcTemplate db;
    private final CooperationService cooperation;
    private final BillingEntitlements entitlements;
    private final BillingMembers memberViews;
    private final BillingPayments paymentLedger;

    /**
     * 收费规则：是否收费、新用户试用天数、月价与折后百分比。
     *
     * @param paymentRequired  是否启用收费，false 时该对象一直免费
     * @param trialDays        建号后的试用天数，0 表示不给试用
     * @param price            月单价（未折扣）
     * @param discountPercent  折扣百分比，100 表示不打折
     */
    public record Policy(boolean paymentRequired, int trialDays, BigDecimal price, int discountPercent) {}
    /**
     * 权益判定结果。
     *
     * @param allowed        当前是否允许执行写操作；false 时前端应按 402 处理
     * @param reason         判定说明，会直接展示给用户
     * @param validUntil     权益到期日，长期有效或无需收费时为 null
     * @param canViewHistory 是否仍可查看历史数据；账号禁用或身份变更时为 false
     */
    public record Access(boolean allowed, String reason, LocalDate validUntil, boolean canViewHistory) {
        public Access(boolean allowed, String reason, LocalDate validUntil) {
            this(allowed, reason, validUntil, allowed);
        }
    }

    /**
     * 可收费对象视图，附带是否免收费与可选套餐。
     *
     * @param paymentAmount 该对象当前的实付月价，免收费或已豁免时为 0
     */
    public record Target(String id, String name, boolean exempt, BigDecimal paymentAmount, List<RechargeService.Plan> plans) {}
    public record Payment(String id, String audience, String targetId, String targetName, BigDecimal amount,
                          LocalDate from, LocalDate until, String reference, LocalDateTime createdAt) {}
    public record PaymentCommand(String reference, Integer months) {}

    /**
     * 当前管理员可管理的收费范围。
     *
     * @return 0 表示平台级（超管，可管所有对象）；大于 0 表示只能管理该机构内的对象；非管理员直接抛业务异常
     */
    public long managementScope() {
        return entitlements.managementScope();
    }

    /**
     * 当前登录用户 ID，用于记录缴费的经办人。
     *
     * @return 用户 ID
     */
    public Long currentUser() {
        return entitlements.currentUser();
    }

    /**
     * 判定指定用户当前的会员权益，JWT 过滤器每个请求都会调用一次。
     * <p>
     * 依次考虑：账号是否存在且启用、角色与机构是否与会话一致、机构是否禁用/订阅到期、
     * 个人缴费或机构开通、DEEP 模式的特殊约束。返回的 reason 会原样展示给用户，因此不要带内部细节。
     *
     * @param id     用户 ID
     * @param tenant 令牌中的机构 ID
     * @param role   令牌中的角色
     * @return 判定结果；未登录或账号已变更时 canViewHistory 也为 false
     */
    public Access access(Long id, Long tenant, String role) {
        return entitlements.access(id, tenant, role);
    }

    /**
     * 判断学生在指定机构下是否有过付费开通（个人缴费或机构赠送的月数），用于限制未付费用户的功能。
     *
     * @param student 学生用户 ID
     * @param tenant  机构 ID
     * @return 存在有效期内且金额大于 0 的记录时返回 true
     */
    public boolean hasPurchasedStudentAccess(long student, Long tenant) {
        return entitlements.hasPurchasedStudentAccess(student, tenant);
    }

    /**
     * 读取某个收费对象类型当前生效的收费规则（平台管理员专用）。
     *
     * @param audience 收费对象类型：STUDENT / TEACHER / INSTITUTION
     * @return 生效规则；未配置时返回不收费的默认规则
     */
    public Policy managedPolicy(String audience) {
        entitlements.requirePlatform();
        return entitlements.policy(entitlements.scopeFor(audience), audience);
    }

    /**
     * 保存收费规则（平台管理员专用），按「范围 + 对象类型」有则更新无则插入。
     * <p>
     * 入参会做边界校验：试用天数 0–365、金额非负且最多两位小数、折扣 0–100。
     *
     * @param audience 收费对象类型
     * @param policy   新规则
     */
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
        log.info("收费方案已发布 audience={}, scope={}, paymentRequired={}, trialDays={}, price={}, discount={}",
                audience, scope, policy.paymentRequired(), policy.trialDays(), policy.price(), policy.discountPercent());
    }

    /**
     * 搜索可收费对象并带出实付月价与可选套餐（平台管理员专用），最多返回 100 条。
     *
     * @param audience 收费对象类型
     * @param query    名称关键字，可空
     * @return 对象列表；免收费或已豁免的对象月价为 0 且不带套餐
     */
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

    /**
     * 设置或取消对象的免收费标记（平台管理员专用）。
     * <p>
     * 合作模式下的学生权益由机构合作统一管理，因此非 LEGACY 机构的该操作会被拒绝，
     * 避免与机构开通报废同一份权益。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @param value    true 免收费，false 取消豁免
     */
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
        log.info("免收费标记已更新 audience={}, targetId={}, exempt={}, tenantId={}", audience, id, value, tenant);
    }

    public record Member(String id, String name, String role, String state, String source, LocalDate validUntil,
                         boolean usable, String reason) {}

    public record MemberOrganization(Long id, String name, int status, LocalDate subscriptionUntil) {}

    public record MemberOverview(MemberOrganization organization, List<Member> members) {}

    /** 与 access() 同序的总判定结果。 */
    record Verdict(boolean usable, String reason, LocalDate until) {}

    /**
     * 机构成员会员概览：机构管理员看本机构，平台管理员需显式指定机构。
     *
     * @param requestedTenant 机构 ID，机构管理员可不传
     * @param query           成员姓名关键字，可空
     * @return 机构信息与成员列表
     */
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

    /**
     * 查询仍有效的临时试用记录（平台管理员专用），最多 100 条。
     *
     * @return 试用记录列表
     */
    public List<TrialGrant> trialGrants() {
        return paymentLedger.trialGrants();
    }

    /**
     * 发放临时试用（平台管理员专用），到期日限制在今天到一年内。
     *
     * @param audience  收费对象类型
     * @param id        对象 ID
     * @param expiresAt 试用到期日（当天仍然有效）
     */
    @Transactional
    public void grantTrial(String audience, Long id, LocalDate expiresAt) {
        paymentLedger.grantTrial(audience, id, expiresAt);
        log.info("临时试用已发放 audience={}, targetId={}, expiresAt={}", audience, id, expiresAt);
    }

    /**
     * 撤销临时试用（平台管理员专用），撤销后立即回到按收费规则判定。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     */
    @Transactional
    public void revokeTrial(String audience, Long id) {
        paymentLedger.revokeTrial(audience, id);
        log.info("临时试用已撤销 audience={}, targetId={}", audience, id);
    }

    /**
     * 人工登记线下转账到账（平台管理员专用）：凭证号去重后按套餐月数追加一条权益记录。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @param command  转账凭证号与缴费月数
     */
    @Transactional
    public void recordPayment(String audience, Long id, PaymentCommand command) {
        paymentLedger.recordPayment(audience, id, command);
        log.info("缴费到账已登记 audience={}, targetId={}, months={}, reference={}", audience, id, command.months(), command.reference());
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

    /**
     * 查询缴费流水（平台管理员专用），按登记时间倒序取最近 200 条。
     *
     * @return 缴费记录列表
     */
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
