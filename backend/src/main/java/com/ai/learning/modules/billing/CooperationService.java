package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Collections;
import java.util.UUID;

/**
 * 机构合作：维护机构的合作模式（LEGACY / GENERAL / DEEP）、学生月数余额与推荐返点。
 * <p>
 * 三种模式的差别：LEGACY 为存量机构，机构与学生各自按平台规则缴费；
 * GENERAL 由平台对机构收费、学生可用机构邀请码享受折扣，订单产生返点；
 * DEEP 免收机构订阅费，机构按「学生月数」采购并按人头给本校学生开通。
 * <p>
 * 学生月数扣减依赖 {@code UPDATE ... WHERE student_months >= ?} 的条件更新做原子扣减，
 * 扣减失败即余额不足。切换模式会重置邀请码（旧邀请链接随之失效），因为邀请码的用途随模式改变。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CooperationService {
    private final JdbcTemplate db;
    private final StaffAccess access;

    public record Setting(String mode, BigDecimal studentMonthPrice, int studentMonths, String inviteCode,
                          int discountPercent, int rebatePercent) {}
    public record Terms(BigDecimal studentMonthPrice, Integer discountPercent, Integer rebatePercent) {}
    public record Change(String mode, Terms terms) {}
    public record Grant(UUID id, Long studentId, Integer months) {}
    public record Entry(String id, String studentName, int months, LocalDate from, LocalDate until) {}
    public record Rebate(String orderId, BigDecimal paid, BigDecimal reward, String status) {}
    public record PlatformRebate(String orderId, String institution, BigDecimal paid, BigDecimal reward) {}
    public record Overview(Setting setting, List<Entry> grants, List<Rebate> rebates) {}
    public record Referral(long tenant, int discount, int rebate) {}

    /**
     * 读取单个机构的合作设置。
     *
     * @param tenant 机构 ID
     * @return 合作设置；未启用合作的机构返回 null（视为 LEGACY）
     */
    public Setting setting(Long tenant) {
        if (tenant == null || tenant <= 0) return null;
        return db.query("""
                SELECT mode,student_month_price,student_months,invite_code,discount_percent,rebate_percent
                FROM t_institution_cooperation WHERE tenant_id=?
                """, (rs,n) -> new Setting(rs.getString(1),rs.getBigDecimal(2),rs.getInt(3),rs.getString(4),
                rs.getInt(5),rs.getInt(6)),tenant).stream().findFirst().orElse(null);
    }

    /**
     * 批量读取多个机构的合作设置（平台管理员专用），避免列表页逐条查询。
     *
     * @param tenants 机构 ID 列表
     * @return 机构 ID → 合作设置；无设置的机构不出现在结果中
     */
    public Map<Long, Setting> settings(List<Long> tenants) {
        requirePlatform();
        if (tenants.isEmpty()) return Map.of();
        String placeholders = String.join(",", Collections.nCopies(tenants.size(), "?"));
        Map<Long, Setting> settings = new HashMap<>();
        db.query("""
                SELECT tenant_id,mode,student_month_price,student_months,invite_code,discount_percent,rebate_percent
                FROM t_institution_cooperation WHERE tenant_id IN (
                """ + placeholders + ")", rs -> {
            settings.put(rs.getLong(1), new Setting(rs.getString(2), rs.getBigDecimal(3), rs.getInt(4),
                    rs.getString(5), rs.getInt(6), rs.getInt(7)));
        }, tenants.toArray());
        return settings;
    }

    /**
     * 切换机构合作模式并保存条件（平台管理员专用）。
     * <p>
     * 切到 GENERAL 时必须先配置好平台机构与学生收费政策及在售套餐，否则无法计算返点；
     * 同一模式内重复调用会保留原邀请码，模式变化则换新码。
     *
     * @param tenant 机构 ID
     * @param change 新模式与合作条件
     */
    @Transactional
    public void change(long tenant, Change change) {
        requirePlatform();
        validate(change.mode(), change.terms());
        if (db.queryForList("SELECT id FROM t_tenant WHERE id=? AND deleted=0 FOR UPDATE", Long.class, tenant).isEmpty())
            throw new BusinessException("机构不存在");
        Setting previous = setting(tenant);
        if ("GENERAL".equals(change.mode()) && (previous == null || !"GENERAL".equals(previous.mode()))) requireGeneralPlans();
        if (previous == null) {
            initialize(tenant, change.mode(), change.terms());
        } else if ("DEEP".equals(change.mode())) {
            db.update("UPDATE t_institution_cooperation SET mode='DEEP',student_month_price=?,invite_code=? WHERE tenant_id=?",
                    change.terms().studentMonthPrice(), inviteForMode(previous, "DEEP"), tenant);
        } else {
            db.update("""
                    UPDATE t_institution_cooperation SET mode='GENERAL',invite_code=?,discount_percent=?,rebate_percent=?
                    WHERE tenant_id=?
                    """, inviteForMode(previous, "GENERAL"),
                    change.terms().discountPercent(), change.terms().rebatePercent(), tenant);
        }
        log.info("机构合作模式已变更 tenantId={}, from={}, to={}, studentMonthPrice={}, discountPercent={}, rebatePercent={}",
                tenant, previous == null ? "LEGACY" : previous.mode(), change.mode(), change.terms().studentMonthPrice(),
                change.terms().discountPercent(), change.terms().rebatePercent());
    }

    void requireGeneralPlans() {
        for (String audience : List.of("INSTITUTION", "STUDENT")) {
            var rates = db.query("""
                    SELECT price * discount_percent / 100 FROM t_access_policy
                    WHERE scope_id=0 AND audience=? AND payment_required=1
                    """, (rs, n) -> rs.getBigDecimal(1).setScale(2, RoundingMode.HALF_UP), audience);
            if (rates.isEmpty() || rates.get(0).signum() <= 0 || RechargeService.plans(db,0,audience,rates.get(0)).isEmpty())
                throw new BusinessException("请先配置平台机构和学生的收费政策及在售套餐");
        }
    }

    // 合作模式切换会改变邀请码的用途，旧链接随之失效。
    private String inviteForMode(Setting previous, String mode) {
        String code = previous.inviteCode();
        return mode.equals(previous.mode()) && code != null && !code.isBlank() ? code : newInviteCode();
    }

    private String newInviteCode() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * 取机构的合作模式，未配置时按 LEGACY 处理。
     * <p>
     * 会员判定大量依赖该返回值，不要在其它地方另写一套模式推断。
     *
     * @param tenant 机构 ID
     * @return LEGACY / GENERAL / DEEP
     */
    public String mode(Long tenant) {
        Setting setting = setting(tenant);
        return setting == null ? "LEGACY" : setting.mode();
    }

    void initialize(long tenant, String mode, Terms terms) {
        validate(mode, terms);
        db.update("""
                INSERT INTO t_institution_cooperation (tenant_id,mode,student_month_price,invite_code,discount_percent,rebate_percent)
                VALUES (?,?,?,?,?,?)
                """, tenant, mode, "DEEP".equals(mode) ? terms.studentMonthPrice() : BigDecimal.ZERO,
                newInviteCode(),
                "GENERAL".equals(mode) ? terms.discountPercent() : 0, "GENERAL".equals(mode) ? terms.rebatePercent() : 0);
    }

    void validate(String mode, Terms terms) {
        if ("DEEP".equals(mode) && terms != null && terms.studentMonthPrice() != null
                && terms.studentMonthPrice().signum() > 0 && terms.studentMonthPrice().compareTo(new BigDecimal("8333333.33")) <= 0
                && terms.studentMonthPrice().stripTrailingZeros().scale() <= 2) return;
        if ("GENERAL".equals(mode) && terms != null && percent(terms.discountPercent(), 99) && percent(terms.rebatePercent(), 100)) return;
        throw new BusinessException("请填写有效的合作条件（采购月价或邀请码优惠、返利比例）");
    }

    private boolean percent(Integer value, int max) { return value != null && value >= 0 && value <= max; }

    /**
     * 机构视角的合作概览：当前设置、最近的月数开通记录与返点记录，各取 100 条。
     *
     * @return 合作概览
     */
    public Overview overview() {
        requirePlatform();
        access.requireAdmin();
        long tenant = access.tenant();
        return new Overview(setting(tenant), db.query("""
                SELECT g.id,u.user_name,g.months,g.valid_from,g.valid_until FROM t_student_month_grant g
                JOIN t_user u ON u.id=g.student_id AND u.tenant_id=g.tenant_id
                WHERE g.tenant_id=? ORDER BY g.created_at DESC,g.id DESC LIMIT 100
                """, (rs,n) -> new Entry(rs.getString(1),rs.getString(2),rs.getInt(3),
                rs.getObject(4,LocalDate.class),rs.getObject(5,LocalDate.class)),tenant), db.query("""
                SELECT o.id,o.amount,c.rebate_amount,c.rebate_status FROM t_cooperation_order c
                JOIN t_recharge_order o ON o.id=c.order_id
                WHERE c.referral_tenant=? AND c.rebate_status IS NOT NULL ORDER BY o.reviewed_at DESC LIMIT 100
                """, (rs,n) -> new Rebate(rs.getString(1),rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getString(4)),tenant));
    }

    /**
     * 待结算的推荐返点（平台管理员专用），只列出已审核通过的订单。
     *
     * @return 待结算返点列表
     */
    public List<PlatformRebate> pendingRebates() {
        requirePlatform();
        return db.query("""
                SELECT o.id,t.tenant_name,o.amount,c.rebate_amount FROM t_cooperation_order c
                JOIN t_recharge_order o ON o.id=c.order_id AND o.status='APPROVED'
                JOIN t_tenant t ON t.id=c.referral_tenant WHERE c.rebate_status='PENDING'
                ORDER BY o.reviewed_at,o.id LIMIT 100
                """, (rs,n) -> new PlatformRebate(rs.getString(1),rs.getString(2),rs.getBigDecimal(3),rs.getBigDecimal(4)));
    }

    /**
     * 标记返点已结算（平台管理员专用）；状态不是 PENDING 时视为重复操作并报错。
     *
     * @param id    合作订单 ID
     * @param actor 操作人用户 ID
     */
    public void settleRebate(UUID id, long actor) {
        requirePlatform();
        if (db.update("""
                UPDATE t_cooperation_order SET rebate_status='SETTLED',rebate_settled_by=?,rebate_settled_at=NOW()
                WHERE order_id=? AND rebate_status='PENDING'
                """, actor,id.toString()) != 1) throw new BusinessException("返点不存在或已结算");
        log.info("返点已标记结算 orderId={}, settledBy={}", id, actor);
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理机构合作");
    }

    /**
     * 机构为学生开通月数（DEEP 模式）：先原子扣减机构剩余学生月数，再追加一条开通记录。
     * <p>
     * 只允许本机构有效学生；同一开通请求 ID 重复提交会被识别并直接返回（幂等）。
     * 起算日紧接该学生历史最大到期日，已过期则从今天起算。
     *
     * @param command 开通请求（请求 ID、学生、月数）
     * @param actor   操作人用户 ID
     */
    @Transactional
    public void grant(Grant command, long actor) {
        requirePlatform();
        access.requireAdmin();
        long tenant = access.tenant();
        if (command.id() == null || command.studentId() == null || command.months() == null
                || command.months() < 1 || command.months() > 120) throw new BusinessException("请选择学生及开通月份");
        var student = access.account(command.studentId(), "STUDENT");
        if (!Long.valueOf(tenant).equals(student.getTenantId()) || !Byte.valueOf((byte)1).equals(student.getStatus()))
            throw new BusinessException("请选择本机构的有效学生");
        if (db.queryForList("SELECT id FROM t_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=1 AND role='STUDENT' FOR UPDATE",
                Long.class, student.getId(), tenant).isEmpty()) throw new BusinessException("请选择本机构的有效学生");
        var previous = db.queryForList("SELECT id FROM t_student_month_grant WHERE id=? AND tenant_id=? AND student_id=?",
                String.class, command.id().toString(), tenant, student.getId());
        if (!previous.isEmpty()) {
            log.warn("学生月数开通请求重复提交，已幂等跳过 tenantId={}, requestId={}, studentId={}",
                    tenant, command.id(), student.getId());
            return;
        }
        if (db.update("""
                UPDATE t_institution_cooperation SET student_months=student_months-?
                WHERE tenant_id=? AND mode='DEEP' AND student_months>=?
                """, command.months(), tenant, command.months()) != 1)
            throw new BusinessException("仅深度合作机构可开通，或剩余学生月数不足");
        LocalDate today = LocalDate.now();
        LocalDate last = latestStudentEnd(student.getId());
        LocalDate first = last == null || last.isBefore(today) ? today : last.plusDays(1);
        db.update("""
                INSERT INTO t_student_month_grant (id,tenant_id,student_id,months,valid_from,valid_until,recorded_by)
                VALUES (?,?,?,?,?,?,?)
                """,command.id().toString(),tenant,student.getId(),command.months(),first,first.plusMonths(command.months()).minusDays(1),actor);
        log.info("学生月数已开通 tenantId={}, studentId={}, months={}, validFrom={}, validUntil={}, actor={}",
                tenant, student.getId(), command.months(), first, first.plusMonths(command.months()).minusDays(1), actor);
    }

    /**
     * 取学生当前总到期日：个人缴费记录与机构开通记录中的最大值。
     *
     * @param student 学生用户 ID
     * @return 最大到期日；没有任何记录时返回 null
     */
    LocalDate latestStudentEnd(long student) {
        return db.queryForObject("""
                SELECT MAX(ends_on) FROM (
                    SELECT MAX(valid_until) ends_on FROM t_access_payment WHERE audience='STUDENT' AND target_id=?
                    UNION ALL SELECT MAX(valid_until) FROM t_student_month_grant WHERE student_id=?
                ) terms
                """,LocalDate.class,student,student);
    }

    /**
     * 取覆盖今天的机构开通到期日。
     *
     * @param student 学生用户 ID
     * @param today   判定基准日
     * @return 到期日；当前没有生效中的开通时返回 null
     */
    LocalDate activeStudentGrant(long student, LocalDate today) {
        return db.queryForObject("""
                SELECT MAX(valid_until) FROM t_student_month_grant WHERE student_id=? AND valid_from<=? AND valid_until>=?
                """, LocalDate.class,student,today,today);
    }

    /**
     * 采购学生月数后给机构加余额；机构未启用月数采购时抛业务异常。
     *
     * @param tenant 机构 ID
     * @param months 采购月数
     */
    void creditMonths(long tenant, int months) {
        if (db.update("UPDATE t_institution_cooperation SET student_months=student_months+? WHERE tenant_id=?",
                months,tenant) != 1) throw new BusinessException("该机构未启用学生月数采购");
    }

    public record StudentInvite(long tenant, String institution, String mode) {
        public boolean enrollment() { return "DEEP".equals(mode); }
    }

    /**
     * 校验邀请码并取出对应机构信息，供学生注册/加入时使用。
     *
     * @param code 12 位邀请码
     * @param lock true 时对合作记录加行锁，防止邀请码被并发核销
     * @return 机构信息；DEEP 模式表示走「加入机构」而非注册新账号
     */
    public StudentInvite studentInvite(String code, boolean lock) {
        if (code == null || !code.matches("[A-Za-z0-9]{12}")) throw new BusinessException("邀请码无效");
        return db.query("""
                SELECT c.tenant_id, t.tenant_name, c.mode FROM t_institution_cooperation c
                JOIN t_tenant t ON t.id=c.tenant_id AND t.status=1 AND t.deleted=0
                WHERE c.mode IN ('DEEP','GENERAL') AND c.invite_code=?
                """ + (lock ? " FOR UPDATE" : ""),
                (rs,n) -> new StudentInvite(rs.getLong(1), rs.getString(2), rs.getString(3)),
                code.toUpperCase(java.util.Locale.ROOT))
                .stream().findFirst().orElseThrow(() -> new BusinessException("邀请码无效或机构已停用"));
    }

    /** 推荐关系与学生账号的租户归属独立。 */
    /**
     * 记录学生与推荐机构的关联，仅用于后续首单折扣与返点归属。
     * <p>
     * 推荐关系与学生实际的租户归属相互独立，不要据此做租户隔离判断。
     *
     * @param student 学生用户 ID
     * @param tenant  推荐机构 ID
     */
    public void registerStudentReferral(long student, long tenant) {
        db.update("INSERT INTO t_student_referral (student_id, referral_tenant) VALUES (?, ?)", student, tenant);
    }

    record RegisteredInvite(String code, String institution) {}

    RegisteredInvite registeredInvite(long student) {
        return db.query("""
                SELECT c.invite_code, t.tenant_name FROM t_student_referral r
                JOIN t_institution_cooperation c ON c.tenant_id=r.referral_tenant AND c.mode='GENERAL'
                JOIN t_tenant t ON t.id=c.tenant_id AND t.status=1 AND t.deleted=0
                WHERE r.student_id=? AND c.invite_code IS NOT NULL AND c.invite_code <> ''
                """, (rs,n) -> new RegisteredInvite(rs.getString(1), rs.getString(2)), student)
                .stream().findFirst().orElse(null);
    }

    Referral referral(String code, long student) {
        Long registeredTenant = db.query("""
                SELECT referral_tenant FROM t_student_referral WHERE student_id=?
                """, rs -> rs.next() ? rs.getLong(1) : null, student);
        boolean supplied = code != null && !code.isBlank();
        if (!supplied && registeredTenant == null) return null;
        if (db.queryForObject("""
                SELECT COUNT(*) FROM t_access_payment WHERE audience='STUDENT' AND target_id=?
                """, Long.class, student) > 0) {
            if (!supplied) return null;
            throw new BusinessException("邀请码仅适用于首笔学生付费订单");
        }
        if (!supplied) {
            RegisteredInvite registered = registeredInvite(student);
            return registered == null ? null : activeReferral(registered.code());
        }
        Referral referral = activeReferral(code);
        if (registeredTenant != null && registeredTenant != referral.tenant())
            throw new BusinessException("该学生已关联其他推荐机构");
        return referral;
    }

    private Referral activeReferral(String code) {
        if (code == null || !code.matches("[A-Za-z0-9]{12}")) throw new BusinessException("邀请码无效");
        return db.query("""
                SELECT c.tenant_id,c.discount_percent,c.rebate_percent FROM t_institution_cooperation c
                JOIN t_tenant t ON t.id=c.tenant_id AND t.status=1 AND t.deleted=0
                WHERE c.mode='GENERAL' AND c.invite_code=?
                """, (rs,n) -> new Referral(rs.getLong(1),rs.getInt(2),rs.getInt(3)),code.toUpperCase(java.util.Locale.ROOT))
                .stream().findFirst().orElseThrow(() -> new BusinessException("邀请码无效或机构已停止推荐"));
    }

    static BigDecimal ratio(BigDecimal amount, int percent) {
        return amount.multiply(BigDecimal.valueOf(percent)).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
}
