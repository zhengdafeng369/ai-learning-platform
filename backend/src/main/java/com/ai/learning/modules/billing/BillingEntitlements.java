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

    /**
     * 解析当前登录管理员的收费管理范围。
     *
     * @return 0 表示平台级（超管）；大于 0 表示该机构内；既非超管也非机构管理员时抛业务异常
     */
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

    /**
     * 管理类操作的前置校验：只有平台超级管理员可以改收费规则、登记缴费与发放试用。
     * <p>
     * 注意机构管理员也会走到这里，因此权限不足时抛出的是业务异常（400）而非 403。
     */
    void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理收费");
    }

    /**
     * 权益判定主逻辑，判定顺序决定最终提示文案，改动时需与 {@code BillingMembers.verdict} 保持一致。
     * <p>
     * 顺序：账号存在且启用 → 角色/机构与令牌一致（否则视为身份变更，连历史也不可看）→ 超管直接放行
     * → 机构状态与订阅 → 个人缴费或机构开通 → DEEP/GENERAL 合作模式的差异化处理。
     * 个人缴费有效期独立于机构订阅，机构到期不会抹掉已付费学生的权益。
     *
     * @param id     用户 ID
     * @param tenant 令牌中的机构 ID
     * @param role   令牌中的角色
     * @return 判定结果
     */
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

    /**
     * 按「临时试用 → 免费 → 已缴费 → 建号试用期」的顺序判定单个对象的权益。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @param scope    规则生效范围，0 表示平台默认规则
     * @param created  对象创建时间，用于计算建号试用期
     * @param blocked  判定为不可用时的提示文案
     * @return 判定结果，不可用时仍可查看历史
     */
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

    /**
     * 取对象在有效期内、覆盖今天的最大到期日。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @param today    判定基准日
     * @return 到期日；没有任何有效记录时返回 null
     */
    LocalDate activePaymentEnd(String audience, long id, LocalDate today) {
        return db.queryForObject("""
                SELECT MAX(valid_until) FROM t_access_payment
                WHERE audience = ? AND target_id = ? AND valid_from <= ? AND valid_until >= ?
                """, LocalDate.class, audience, id, today, today);
    }

    /**
     * 校验收费对象存在且落在当前管理员的管理范围内。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @param lock     true 时加行锁（用于充值/入账防并发重复提交）
     * @return 对象所属机构 ID，机构类型对象返回 0
     * @throws BusinessException 对象不存在或越出管理范围
     */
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

    /**
     * 计算规则查询范围：除机构外的对象由机构管理员管本机构，超管管平台级（0）；
     * 机构本身只能由平台管理员收费，因此机构管理员传入 INSTITUTION 会被拒绝。
     *
     * @param audience 收费对象类型
     * @return 规则范围 ID
     */
    long scopeFor(String audience) {
        if (!AUDIENCES.contains(audience)) throw new BusinessException("无效的收费对象");
        long scope = managementScope();
        if ("INSTITUTION".equals(audience) && scope != 0) throw new BusinessException("机构收费由平台管理员管理");
        return scope;
    }

    /**
     * 读取生效收费规则：优先取机构自有规则，没有则回落到平台默认（scope_id 为 0）。
     *
     * @param scope    机构 ID，0 表示平台默认
     * @param audience 收费对象类型
     * @return 规则；完全未配置时返回「不收费、无试用、月价 0」的默认值
     */
    BillingService.Policy policy(long scope, String audience) {
        return db.query("""
                SELECT payment_required, trial_days, price, discount_percent FROM t_access_policy
                WHERE audience = ? AND scope_id IN (0, ?) ORDER BY scope_id DESC LIMIT 1
                """, (rs, n) -> new BillingService.Policy(rs.getBoolean(1), rs.getInt(2), rs.getBigDecimal(3), rs.getInt(4)),
                audience, scope)
                .stream().findFirst().orElse(new BillingService.Policy(false, 0, BigDecimal.ZERO, 100));
    }

    /**
     * 按折扣百分比计算实付月价，四舍五入保留两位小数。
     *
     * @param policy 收费规则
     * @return 折后金额，0 表示免费
     */
    BigDecimal effectivePrice(BillingService.Policy policy) {
        return policy.price().multiply(BigDecimal.valueOf(policy.discountPercent()))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    /**
     * 判断对象是否被平台单独设置为免收费。
     *
     * @param audience 收费对象类型
     * @param id       对象 ID
     * @return 存在豁免记录时返回 true
     */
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
