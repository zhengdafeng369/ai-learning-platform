package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 处理充值申请与审核。事务内使用订单快照和锁定记录，避免重复入账。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RechargeService {
    static final List<Integer> MONTHS = List.of(1, 3, 6, 12);
    private final JdbcTemplate db;
    private final BillingService billing;
    private final RechargeCatalog catalog;
    private final InstitutionWallet wallet;
    private final CooperationService cooperation;
    private final PackageUsage packageUsage;
    private static final String WALLET = "INSTITUTION_WALLET";
    private static final String STUDENT_MONTHS = "STUDENT_MONTHS";

    public record Quote(String audience, BigDecimal originalPrice, int discountPercent, int trialDays,
                        BigDecimal monthlyAmount, List<Plan> plans) {}
    public record Plan(int months, BigDecimal amount, int discountPercent, PackageBenefits benefits, String packageVersion) {
        public Plan(int months, BigDecimal amount, int discountPercent) {
            this(months, amount, discountPercent, null, null);
        }
    }
    public record Contact(String name, String phone, String email) {}
    public record Publication(List<Integer> months, Map<Integer, Integer> discounts, Map<Integer, PackageBenefits> benefits) {
        public Publication(List<Integer> months, Map<Integer, Integer> discounts) {
            this(months, discounts, null);
        }
    }
    public record Order(String id, String audience, String targetName, BigDecimal amount, int days, Integer months,
                        String reference, String status, LocalDateTime createdAt) {}
    public record Page(Quote quote, Contact contact, LocalDate membershipUntil, WalletSummary wallet, String cooperationMode, boolean acceptsInvite, CooperationService.RegisteredInvite registeredInvite, List<Order> orders, List<PackageUsage.Balance> benefitsUsage, String institutionName, boolean canBindInvite) {}
    public record WalletSummary(BigDecimal balance, List<InstitutionWallet.Entry> entries, boolean topupAllowed) {}
    public record Topup(String reference, BigDecimal amount) {}
    public record Submission(String reference, BigDecimal quotedAmount, Integer months, String inviteCode, String packageVersion) {
        public Submission(String reference, BigDecimal quotedAmount, Integer months, String inviteCode) {
            this(reference, quotedAmount, months, inviteCode, null);
        }
        public Submission(String reference, BigDecimal quotedAmount, Integer months) { this(reference, quotedAmount, months, null, null); }
    }
    public record InviteQuote(BigDecimal amount, int discountPercent) {}
    public record MonthPurchase(String reference, Integer months, BigDecimal quotedAmount) {}
    public record Decision(Boolean approve, BigDecimal receivedAmount) {}
    record Target(String audience, long id, long scope) {}

    /**
     * 组装「我的充值」页面数据：报价、可选套餐、会员到期日、钱包、合作模式与最近订单。
     * <p>
     * 是否展示邀请码入口、是否允许充值都取决于当前账号的合作模式与是否已有缴费记录，
     * 前端不要自行推断这些开关。
     *
     * @return 充值页面数据
     */
    public Page mine() {
        long actor = billing.currentUser();
        Target target = target(actor);
        String mode = actorMode(target);
        LocalDate membershipUntil = target == null ? null : "STUDENT".equals(target.audience())
                ? cooperation.latestStudentEnd(target.id()) : db.queryForObject("""
                SELECT MAX(valid_until) FROM t_access_payment WHERE audience=? AND target_id=?
                """, LocalDate.class, target.audience(), target.id());
        boolean acceptsInvite = target != null && "STUDENT".equals(target.audience())
                && ("GENERAL".equals(mode) || isIndependent(target))
                && db.queryForObject("SELECT COUNT(*) FROM t_access_payment WHERE audience='STUDENT' AND target_id=?",
                        Long.class,target.id()) == 0;
        return new Page(target == null ? null : quote(target),
                target == null ? null : catalog.contact(contactScope(target)), membershipUntil,
                target != null && "INSTITUTION".equals(target.audience()) ? walletSummary(target.id(), mode) : null,
                mode, acceptsInvite, target != null && platformStudent(target) ? cooperation.registeredInvite(target.id()) : null,
                list("o.requester_id = ? OR (o.audience IN (?,?) AND o.target_id=?)", actor, WALLET, STUDENT_MONTHS,
                        target != null && "INSTITUTION".equals(target.audience()) ? target.id() : 0L),
                target == null ? List.of() : packageUsage.balances(actor, target.audience()),
                studentInstitution(target),
                target != null && "STUDENT".equals(target.audience()) && isIndependent(target) && canBindInvite(actor));
    }

    private String studentInstitution(Target target) {
        if (target == null || !"STUDENT".equals(target.audience()) || isIndependent(target)) return null;
        return db.query("SELECT tenant_name FROM t_tenant WHERE id=? AND deleted=0",
                (rs, row) -> rs.getString(1), target.scope()).stream().findFirst().orElse(null);
    }

    private boolean canBindInvite(long student) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT NOT EXISTS (SELECT 1 FROM t_student_referral WHERE student_id=?)
                  AND NOT EXISTS (SELECT 1 FROM t_access_payment WHERE audience='STUDENT' AND target_id=?)
                  AND NOT EXISTS (SELECT 1 FROM t_recharge_order WHERE audience='STUDENT' AND target_id=? AND status='PENDING')
                """, Boolean.class, student, student, student));
    }

    /** Lock the student before accepting a referral, the same lock used when submitting a recharge. */
    @Transactional
    public void bindInvite(String code) {
        long student = billing.currentUser();
        Target target = target(student);
        if (target == null || !"STUDENT".equals(target.audience()) || !isIndependent(target))
            throw new BusinessException("仅独立学生可绑定推荐机构");
        billing.lockRechargeTarget(target);
        if (!canBindInvite(student)) throw new BusinessException("已绑定推荐机构或已有缴费、待审核订单");
        var invite = cooperation.studentInvite(clean(code), true);
        if (invite.enrollment()) throw new BusinessException("深度合作邀请码用于注册入学，已有账号请联系机构办理归属");
        cooperation.registerStudentReferral(student, invite.tenant());
        log.info("学生补绑推荐机构，studentId={}, tenantId={}", student, invite.tenant());
    }

    private String actorMode(Target target) {
        if (target == null) return "LEGACY";
        return cooperation.mode("INSTITUTION".equals(target.audience()) ? target.id() : target.scope());
    }

    private boolean isIndependent(Target target) {
        return target.scope()==0 || db.queryForObject("""
                SELECT COUNT(*) FROM t_user WHERE id=? AND LEFT(user_type,12)='INDEPENDENT_'
                """,Long.class,target.id()) > 0;
    }

    private boolean platformStudent(Target target) {
        return "STUDENT".equals(target.audience()) && ("GENERAL".equals(actorMode(target)) || isIndependent(target));
    }

    private boolean platformStudentPurchase(Target target) {
        return platformStudent(target) || ("STUDENT".equals(target.audience()) && "DEEP".equals(actorMode(target)));
    }

    /**
     * 按邀请码试算首单折后价，只读不落库。
     *
     * @param code   邀请码，为空时回落到学生已绑定的推荐机构
     * @param months 套餐月数
     * @return 折后金额与折扣百分比
     */
    public InviteQuote inviteQuote(String code, Integer months) {
        Target target = target(billing.currentUser());
        if (target==null || !platformStudent(target)) throw new BusinessException("此账号不适用推荐优惠");
        var referral=cooperation.referral(clean(code),target.id());
        if (referral==null) throw new BusinessException("请输入邀请码");
        Plan plan=selectedPlan(quote(target),months);
        return new InviteQuote(discounted(plan,referral),referral.discount());
    }

    /**
     * 机构提交学生月数采购申请（待平台审核）。
     * <p>
     * 只允许 DEEP 合作机构；按采购单价实时计算金额并与前端报价比对，价格变动即要求重新确认；
     * 同一凭证号或已有待审申请都会被拒绝，防止重复下单。
     *
     * @param command 凭证号、月数与报价金额
     */
    @Transactional
    public void purchaseMonths(MonthPurchase command) {
        long actor=billing.currentUser();
        Target target=target(actor);
        if (target==null || !"INSTITUTION".equals(target.audience())) {
            throw new BusinessException("仅深度合作机构可以采购学生月数");
        }
        if (command.months()==null || command.months()<1 || command.months()>1200)
            throw new BusinessException("采购数量须为 1 至 1200 个学生月");
        String reference=clean(command.reference());
        if (!reference.matches("[A-Za-z0-9][A-Za-z0-9._/-]{3,99}")) throw new BusinessException("请输入有效转账凭证号");
        billing.lockRechargeTarget(target);
        var setting = cooperation.setting(target.id());
        if (setting == null || !"DEEP".equals(setting.mode()))
            throw new BusinessException("仅深度合作机构可以采购学生月数");
        BigDecimal amount=setting.studentMonthPrice().multiply(BigDecimal.valueOf(command.months()));
        if (command.quotedAmount()==null || amount.compareTo(command.quotedAmount())!=0)
            throw new BusinessException("采购金额已变化，请重新核对");
        if (db.queryForObject("""
                SELECT COUNT(*) FROM t_recharge_order WHERE audience=? AND target_id=? AND status='PENDING'
                """,Long.class,STUDENT_MONTHS,target.id())>0) throw new BusinessException("已有待审核采购申请");
        if (db.queryForObject("SELECT COUNT(*) FROM t_recharge_order WHERE requester_id=? AND reference=?",
                Long.class,actor,reference)>0) throw new BusinessException("该凭证已提交");
        String id=UUID.randomUUID().toString();
        db.update("""
                INSERT INTO t_recharge_order (id,requester_id,audience,target_id,scope_id,amount,days,months,reference)
                VALUES (?,?,?,?,0,?,0,?,?)
                """,id,actor,STUDENT_MONTHS,target.id(),amount,command.months(),reference);
        db.update("INSERT INTO t_cooperation_order(order_id,kind,months) VALUES (?,'MONTH_PURCHASE',?)",id,command.months());
        log.info("机构月数采购申请已写入，orderId={}, tenantId={}, months={}", id, target.id(), command.months());
    }

    private boolean walletTopupAllowed(long tenant, String mode) {
        return "LEGACY".equals(mode) || db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM t_recharge_order
                WHERE scope_id=? AND audience='STUDENT' AND status='PENDING')
                """, Boolean.class, tenant);
    }

    private WalletSummary walletSummary(long tenant, String mode) {
        boolean topupAllowed = walletTopupAllowed(tenant, mode);
        BigDecimal balance = wallet.balance(tenant);
        var entries = wallet.entries(tenant);
        return topupAllowed || balance.signum() != 0 || !entries.isEmpty()
                ? new WalletSummary(balance, entries, topupAllowed) : null;
    }

    /**
     * 当前管理员范围的可用余额，仅当该范围允许使用钱包充值时返回。
     *
     * @return 余额；平台级或不允许使用钱包时返回 null
     */
    public BigDecimal reviewBalance() {
        long scope = billing.managementScope();
        return scope == 0 || !walletTopupAllowed(scope, cooperation.mode(scope)) ? null : wallet.balance(scope);
    }

    /**
     * 机构提交钱包充值申请（待平台审核）。
     * <p>
     * 金额上限 9999999999.99 且最多两位小数，凭证号 4–100 位；
     * 同一机构只允许存在一笔待审充值，凭证号重复视为重复提交。
     *
     * @param command 凭证号与充值金额
     */
    @Transactional
    public void submitWalletTopup(Topup command) {
        long actor = billing.currentUser();
        Target target = target(actor);
        if (target == null || !"INSTITUTION".equals(target.audience())) {
            throw new BusinessException("仅机构管理员可申请为本机构充值");
        }
        String reference = clean(command.reference());
        if (!reference.matches("[A-Za-z0-9][A-Za-z0-9._/-]{3,99}")) {
            throw new BusinessException("请输入 4 至 100 位有效的转账凭证号");
        }
        BigDecimal amount = command.amount();
        if (amount == null || amount.signum() <= 0 || amount.compareTo(new BigDecimal("9999999999.99")) > 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("请输入有效的机构充值金额，最多两位小数");
        }
        billing.lockRechargeTarget(target);
        if (!walletTopupAllowed(target.id(), actorMode(target))) {
            throw new BusinessException("当前合作模式下，只有仍待审核的原学生充值订单可使用机构余额");
        }
        var existing = db.queryForList("""
                SELECT id FROM t_recharge_order WHERE audience=? AND target_id=? AND status='PENDING'
                """, String.class, WALLET, target.id());
        if (!existing.isEmpty()) throw new BusinessException("本机构已有待审核的余额充值申请");
        if (db.queryForObject("SELECT COUNT(*) FROM t_recharge_order WHERE requester_id=? AND reference=?",
                Long.class, actor, reference) > 0) throw new BusinessException("此凭证已提交，请查看充值记录");
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO t_recharge_order (id,requester_id,audience,target_id,scope_id,amount,days,reference)
                VALUES (?,?,?,?,0,?,0,?)
                """, id, actor, WALLET, target.id(), amount, reference);
        log.info("机构余额充值申请已写入，orderId={}, tenantId={}, amount={}", id, target.id(), amount);
    }

    private long contactScope(Target target) {
        if (target.scope() == 0 || isIndependent(target) || platformStudentPurchase(target)) return 0;
        return target.scope();
    }

    private Quote quote(Target target) {
        Target pricing = platformStudentPurchase(target) || (!"INSTITUTION".equals(target.audience()) && isIndependent(target))
                ? new Target(target.audience(),target.id(),0) : target;
        BillingService.Policy policy = billing.rechargePolicy(pricing);
        String mode = actorMode(target);
        boolean deep = "DEEP".equals(mode) && "INSTITUTION".equals(target.audience());
        boolean student = "STUDENT".equals(target.audience());
        BigDecimal monthlyRate = student || policy.paymentRequired() ? billing.effectivePrice(policy) : BigDecimal.ZERO;
        BigDecimal amount = deep ? BigDecimal.ZERO : student ? monthlyRate : billing.rechargePrice(pricing, policy);
        List<Plan> plans = deep ? List.of() : plans(db, pricing.scope(), target.audience(), monthlyRate);
        return new Quote(target.audience(), policy.price(), policy.discountPercent(), policy.trialDays(), amount, plans);
    }

    private Plan selectedPlan(Quote quote,Integer months) {
        if (quote.monthlyAmount().signum()<=0) throw new BusinessException("当前账号无需在线申请充值，请联系所属机构");
        return quote.plans().stream().filter(p -> Integer.valueOf(p.months()).equals(months)).findFirst()
                .orElseThrow(() -> new BusinessException("该充值套餐未发布，请刷新后选择"));
    }

    private BigDecimal discounted(Plan plan,CooperationService.Referral referral) {
        return referral==null ? plan.amount() : CooperationService.ratio(plan.amount(),100-referral.discount())
                .max(new BigDecimal("0.01"));
    }

    /**
     * 读取指定对象类型已发布的套餐配置。
     *
     * @param audience 收费对象类型
     * @return 套餐配置
     */
    public Publication managedPlans(String audience) {
        return catalog.managedPlans(audience);
    }

    /**
     * 发布套餐配置（超级管理员专用）。
     *
     * @param audience    收费对象类型
     * @param publication 期限、折扣与权益
     */
    public void publishPlans(String audience, Publication publication) {
        requirePlatform();
        catalog.publishPlans(audience, publication);
    }

    static List<Plan> plans(JdbcTemplate db, long scope, String audience, BigDecimal monthlyRate) {
        return RechargeCatalog.plans(db, scope, audience, monthlyRate);
    }

    /**
     * 读取当前管理员范围的收费联系方式。
     *
     * @return 联系信息；未配置时返回 null
     */
    public Contact managedContact() {
        return catalog.managedContact();
    }

    /**
     * 保存收费联系方式（超级管理员专用），电话与邮箱至少填一项。
     *
     * @param value 联系信息
     */
    public void saveContact(Contact value) {
        requirePlatform();
        catalog.saveContact(value);
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理收费");
    }

    /**
     * 提交充值申请（个人/机构自助）。
     * <p>
     * 顺序要点：先锁租户与充值目标，再校验凭证号与待审订单，最后按当前报价与套餐版本重新计算金额，
     * 与前端报价不一致时要求刷新后重提，避免审批前后金额被改。凭证号已存在时按幂等处理：
     * 已驳回则提示联系管理员，其余状态直接返回。订单统一落在平台范围由平台审核。
     *
     * @param submission 凭证号、报价金额、套餐月数、邀请码与套餐版本
     */
    @Transactional
    public void submit(Submission submission) {
        long actor = billing.currentUser();
        Target target = target(actor);
        if (target == null) throw new BusinessException("当前账号没有可充值的服务");
        String reference = submission.reference() == null ? "" : submission.reference().strip();
        if (!reference.matches("[A-Za-z0-9][A-Za-z0-9._/-]{3,99}"))
            throw new BusinessException("请输入 4 至 100 位有效的转账凭证号");
        if (target.scope() > 0 && "STUDENT".equals(target.audience())) {
            db.queryForList("SELECT id FROM t_tenant WHERE id=? FOR UPDATE", Long.class, target.scope());
        }
        billing.lockRechargeTarget(target);
        var existing = db.queryForList("""
                SELECT status FROM t_recharge_order WHERE requester_id=? AND reference=?
                """, String.class, actor, reference);
        if (!existing.isEmpty()) {
            if ("REJECTED".equals(existing.get(0))) throw new BusinessException("此凭证已被驳回，请联系收费管理员");
            return;
        }
        if (!db.queryForList("""
                SELECT id FROM t_recharge_order WHERE audience=? AND target_id=? AND status='PENDING'
                """, String.class, target.audience(), target.id()).isEmpty())
            throw new BusinessException("已有待审核充值，请等待处理");
        boolean platform = platformStudentPurchase(target);
        boolean referralAllowed = platformStudent(target);
        if (!referralAllowed && !clean(submission.inviteCode()).isEmpty()) throw new BusinessException("此账号不适用推荐优惠");
        Plan plan=selectedPlan(quote(target),submission.months());
        if (!java.util.Objects.equals(plan.packageVersion(), submission.packageVersion()))
            throw new BusinessException("套餐权益已变化，请刷新后再提交");
        var referral=referralAllowed ? cooperation.referral(clean(submission.inviteCode()),target.id()) : null;
        BigDecimal amount=discounted(plan,referral);
        if (submission.quotedAmount()==null || amount.compareTo(submission.quotedAmount())!=0)
            throw new BusinessException("充值金额已变化，请刷新后再提交");
        String id=UUID.randomUUID().toString();
        // 充值申请统一由平台受理：机构管理员不再审批，订单若落在机构范围将无人可审。
        long orderScope=0;
        db.update("""
                INSERT INTO t_recharge_order (id,requester_id,audience,target_id,scope_id,amount,days,months,reference,package_json)
                VALUES (?,?,?,?,?,?,0,?,?,?)
                """,id,actor,target.audience(),target.id(),orderScope,amount,plan.months(),reference,RechargeCatalog.encode(plan.benefits()));
        if (platform) db.update("""
                INSERT INTO t_cooperation_order (order_id,kind,referral_tenant,discount_percent,rebate_percent,rebate_amount)
                VALUES (?,'PLATFORM_STUDENT',?,?,?,?)
                """,id,referral==null?null:referral.tenant(),referral==null?0:referral.discount(),
                referral==null?0:referral.rebate(),referral==null?BigDecimal.ZERO:CooperationService.ratio(amount,referral.rebate()));
        log.info("充值申请已写入，orderId={}, scope={}, audience={}, targetId={}, months={}, amount={}",
                id, orderScope, target.audience(), target.id(), plan.months(), amount);
    }

    /**
     * 待审核充值申请列表（平台管理员专用），最多 100 条。
     *
     * @return 待处理订单
     */
    public List<Order> pending() {
        requirePlatform();
        long scope = billing.managementScope();
        return list("o.status='PENDING' AND (?=0 OR o.scope_id=?)", scope, scope);
    }

    /**
     * 审核充值申请：通过则加款并发放权益，拒绝只回写状态。
     * <p>
     * 关键约束：审核人不能是自己提交的订单；实收金额必须与订单金额完全一致；
     * 订单行先加 {@code FOR UPDATE} 锁，重复提交同一结果按幂等直接返回。
     * 通过后按申请类型分别处理：钱包充值加余额、学生月数加机构余额、
     * 其余走权益登记（首单推荐订单跳过钱包扣减并置返点为待结算）。
     *
     * @param id       订单 ID
     * @param decision 审核结果与实收金额
     */
    @Transactional
    public void decide(UUID id, Decision decision) {
        requirePlatform();
        long scope = billing.managementScope();
        long actor = billing.currentUser();
        if (decision.approve() == null) throw new BusinessException("请选择审核结果");
        var orders = db.query("""
                SELECT * FROM t_recharge_order WHERE id=? AND (?=0 OR scope_id=?) FOR UPDATE
                """, (rs, n) -> new Locked(new Target(rs.getString("audience"), rs.getLong("target_id"),
                rs.getLong("scope_id")), rs.getLong("requester_id"), rs.getString("status"),
                rs.getBigDecimal("amount"), rs.getInt("days"), rs.getObject("months", Integer.class), rs.getString("reference"), rs.getString("package_json")), id.toString(), scope, scope);
        if (orders.isEmpty()) throw new BusinessException("充值单不存在或不在管理范围");
        Locked order = orders.get(0);
        if (actor == order.requester()) throw new BusinessException("请由其他有权限的管理员审核");
        String status = decision.approve() ? "APPROVED" : "REJECTED";
        if (status.equals(order.status())) {
            log.warn("充值审核重复提交，已幂等跳过 orderId={}, status={}", id, status);
            return;
        }
        if (!"PENDING".equals(order.status())) throw new BusinessException("充值单已处理");
        if (decision.approve()) {
            if (decision.receivedAmount() == null || order.amount().compareTo(decision.receivedAmount()) != 0)
                throw new BusinessException("实收金额与充值单金额不一致");
            Target target = order.target();
            if (List.of(WALLET,STUDENT_MONTHS).contains(target.audience())) {
                billing.lockRechargeTarget(new Target("INSTITUTION",target.id(),0));
            } else if ("STUDENT".equals(target.audience()) && target.scope()==0) {
                var owner=db.queryForList("SELECT COALESCE(tenant_id,0) FROM t_user WHERE id=?",Long.class,target.id());
                if (owner.isEmpty()) throw new BusinessException("学生账号不存在");
                billing.lockRechargeTarget(new Target("STUDENT",target.id(),owner.get(0)));
            } else {
                billing.lockRechargeTarget(target);
            }
        }
        db.update("""
                UPDATE t_recharge_order SET status=?, reviewed_by=?, reviewed_at=NOW() WHERE id=?
                """, status, actor, id.toString());
        if (decision.approve()) {
            Target target = order.target();
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM t_cooperation_order c JOIN t_access_payment p
                    ON p.target_id=? AND p.audience='STUDENT'
                    WHERE c.order_id=? AND c.referral_tenant IS NOT NULL
                    """, Long.class,target.id(),id.toString()) > 0)
                throw new BusinessException("该学生已有缴费记录，首单优惠申请需驳回后重新提交");
            if (WALLET.equals(target.audience())) {
                billing.claimReceipt(order.reference());
                wallet.credit(target.id(), order.amount(), order.reference());
            } else if (STUDENT_MONTHS.equals(target.audience())) {
                billing.claimReceipt(order.reference());
                cooperation.creditMonths(target.id(),order.months());
            } else {
                boolean platform = db.queryForObject("""
                        SELECT COUNT(*) FROM t_cooperation_order WHERE order_id=? AND kind='PLATFORM_STUDENT'
                        """,Long.class,id.toString())>0;
                billing.appendPayment(target.audience(), target.id(), target.scope(), order.amount(),
                        order.days(), order.months(), order.reference(), !platform, order.packageJson());
                if (platform) db.update("""
                        UPDATE t_cooperation_order SET rebate_status='PENDING'
                        WHERE order_id=? AND kind='PLATFORM_STUDENT' AND rebate_amount>0
                        """,id.toString());
            }
        }
        log.info("充值审核状态已写入，orderId={}, reviewerId={}, status={}", id, actor, status);
        if (decision.approve()) {
            log.info("充值审核通过 orderId={}, audience={}, targetId={}, months={}, amount={}",
                    id, order.target().audience(), order.target().id(), order.months(), order.amount());
        } else {
            log.warn("充值审核驳回 orderId={}, audience={}, targetId={}, amount={}",
                    id, order.target().audience(), order.target().id(), order.amount());
        }
    }

    private String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private Target target(long actor) {
        Long tenant = TenantContext.getTenantId();
        String role = String.valueOf(TenantContext.getTenantName());
        return switch (role) {
            case "STUDENT", "TEACHER" -> new Target(role, actor, tenant == null ? 0 : tenant);
            case "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN" -> tenant == null || tenant <= 0
                    ? null : new Target("INSTITUTION", tenant, 0);
            default -> null;
        };
    }

    private List<Order> list(String filter, Object... args) {
        return db.query("""
                SELECT o.*, COALESCE(t.tenant_name,u.user_name,'') AS target_name
                FROM t_recharge_order o
                LEFT JOIN t_tenant t ON o.audience IN ('INSTITUTION','INSTITUTION_WALLET','STUDENT_MONTHS') AND t.id=o.target_id
                LEFT JOIN t_user u ON o.audience NOT IN ('INSTITUTION','INSTITUTION_WALLET','STUDENT_MONTHS') AND u.id=o.target_id
                WHERE
                """ + filter + " ORDER BY o.created_at DESC, o.id DESC LIMIT 100", this::order, args);
    }

    private Order order(ResultSet rs, int n) throws SQLException {
        return new Order(rs.getString("id"), rs.getString("audience"), rs.getString("target_name"),
                rs.getBigDecimal("amount"), rs.getInt("days"), rs.getObject("months", Integer.class), rs.getString("reference"), rs.getString("status"),
                rs.getObject("created_at", LocalDateTime.class));
    }

    private record Locked(Target target, long requester, String status, BigDecimal amount, int days, Integer months, String reference, String packageJson) {}
}
