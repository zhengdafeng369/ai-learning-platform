package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.auth.service.LoginPhone;
import com.ai.learning.modules.auth.service.AuthLimits;
import com.ai.learning.modules.tenant.dto.TenantCreateDTO;
import com.ai.learning.modules.tenant.service.TenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import com.ai.learning.framework.response.Result;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import javax.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 机构合作注册的申请与审核：外部机构提交入驻申请，平台管理员审核通过后开通机构账号。
 * <p>
 * 流程要点：申请先落 {@code t_cooperation_application} 并返回回执 UUID，同一手机号重复提交会命中唯一键；
 * 审核通过时在一个事务内校验合作条款 → 创建机构与管理员账号 → 初始化合作模式，最后回写申请状态并清空密码哈希，
 * 因此审核是不可重复的（只处理 PENDING）。申请阶段存的是 BCrypt 哈希，原文不入库。
 */
@Service
@RequiredArgsConstructor
public class CooperationRegistration {
    private final JdbcTemplate db;
    private final TenantService tenants;
    private final CooperationService cooperation;
    private final BCryptPasswordEncoder encoder;
    private final com.ai.learning.modules.auth.service.PhoneChallenges phones;

    public record Application(@NotBlank @Size(max=100) String tenantName, @NotBlank @Pattern(regexp=LoginPhone.REGEX) String contactPhone,
                              @Email @Size(max=100) String contactEmail, @Size(max=255) String address,
                              @NotBlank @Size(max=64) String adminUserName,
                              @NotBlank String adminPassword,
                              @NotBlank @Pattern(regexp="DEEP|GENERAL") String cooperationIntention,
                              String smsCode) {}
    public record Row(String id,String name,String phone,String email,String adminName,String intention,String status,LocalDateTime createdAt) {}
    public record Review(Boolean approve,String mode,Long packageId,CooperationService.Terms terms) {}

    /**
     * 提交入驻申请。
     * <p>
     * 会校验密码强度、手机号是否已被占用，并要求短信验证码校验通过后把验证时间一并存下来，
     * 供审核通过时直接标记管理员手机已验证。同一手机号已存在待审申请时抛出业务异常并提示用回执查询。
     *
     * @param application 申请表单
     * @return 申请回执
     */
    public UUID apply(Application application) {
        com.ai.learning.modules.auth.service.RegistrationRules.password(application.adminPassword());
        if (db.queryForObject("SELECT COUNT(*) FROM t_user WHERE phone=?",
                Long.class, application.contactPhone()) > 0) throw new BusinessException("该管理员登录手机号已被使用");
        var verifiedAt = phones.verifyRegistration(application.contactPhone(), "institution", application.smsCode());
        UUID receipt = UUID.randomUUID();
        try {
            db.update("""
                    INSERT INTO t_cooperation_application
                    (id,tenant_name,phone,email,address,admin_name,password_hash,intention,phone_verified_at)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    """, receipt.toString(), application.tenantName().strip(), application.contactPhone(),
                    application.contactEmail()==null?"":application.contactEmail(),
                    application.address()==null?"":application.address(), application.adminUserName().strip(),
                    encoder.encode(application.adminPassword()), application.cooperationIntention(), verifiedAt);
        } catch (DuplicateKeyException e) { throw new BusinessException("该申请已提交，请使用原申请回执查询"); }
        return receipt;
    }

    public record ApprovedAccount(long id, String phone) {}

    /**
     * 查询申请通过后创建出来的机构管理员账号，用于开通成功后引导登录。
     *
     * @param receipt 申请回执
     * @return 账号信息；尚未通过或账号已删除时返回 null
     */
    public ApprovedAccount approvedAccount(UUID receipt) {
        return db.query("""
                SELECT u.id, u.phone FROM t_cooperation_application a
                JOIN t_user u ON u.tenant_id=a.tenant_id AND u.phone=a.phone
                WHERE a.id=? AND a.status='APPROVED' AND u.role='ADMIN' AND u.deleted=0
                """, row -> row.next() ? new ApprovedAccount(row.getLong(1), row.getString(2)) : null,
                receipt.toString());
    }

    /**
     * 按回执查询申请状态，供机构在审核前轮询。
     *
     * @param receipt 申请回执
     * @return PENDING / APPROVED / REJECTED；回执不存在时返回 null
     */
    public String status(UUID receipt) {
        if (receipt == null) throw new BusinessException("请填写有效的申请回执");
        return db.query("SELECT status FROM t_cooperation_application WHERE id=?",
                row -> row.next() ? row.getString(1) : null, receipt.toString());
    }

    /**
     * 待审核申请列表（平台管理员专用），最多 100 条。
     *
     * @return 待处理申请
     */
    public List<Row> queue() {
        requirePlatform();
        return db.query("""
                SELECT id,tenant_name,phone,email,admin_name,intention,status,created_at
                FROM t_cooperation_application WHERE status='PENDING' ORDER BY created_at,id LIMIT 100
                """,(rs,n) -> new Row(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7),rs.getObject(8,LocalDateTime.class)));
    }

    /**
     * 审核入驻申请（平台管理员专用）。
     * <p>
     * 通过时要求给出合作模式与合作条款，GENERAL 模式还必须先发布过套餐；随后创建机构与管理员账号、
     * 初始化合作数据，并用 {@code FOR UPDATE} 锁定申请行，防止重复审核。
     * 拒绝时只回写状态。审核动作会记录操作人 ID 与时间。
     *
     * @param id     申请回执
     * @param review 审核结果与开通参数
     * @param actor  审核人用户 ID
     */
    @Transactional
    public void review(UUID id, Review review, long actor) {
        requirePlatform();
        if (review.approve()==null) throw new BusinessException("请选择审核结果");
        var rows = db.queryForList("SELECT * FROM t_cooperation_application WHERE id=? AND status='PENDING' FOR UPDATE",id.toString());
        if (rows.isEmpty()) throw new BusinessException("申请不存在或已经审核");
        Long tenantId=null;
        if (review.approve()) {
            cooperation.validate(review.mode(),review.terms());
            if ("GENERAL".equals(review.mode())) cooperation.requireGeneralPlans();
            if (review.packageId()==null) throw new BusinessException("请选择机构资源套餐");
            var row=rows.get(0);
            var dto=new TenantCreateDTO();
            dto.setTenantName((String)row.get("tenant_name"));
            dto.setContactName((String)row.get("admin_name"));
            dto.setContactPhone((String)row.get("phone"));
            dto.setContactEmail((String)row.get("email"));
            dto.setAddress((String)row.get("address"));
            dto.setPackageId(review.packageId());
            try {
                tenantId = tenants.createReviewed(dto, (String) row.get("admin_name"), (String) row.get("password_hash")).getId();
            } catch (DuplicateKeyException e) {
                throw new BusinessException("开通失败，管理员登录手机号可能已被使用，请核对后处理");
            }
            // 审核前的旧申请仍由管理员账号登录后补验手机号。
            if (row.get("phone_verified_at") != null) {
                db.update("UPDATE t_user SET phone_verified_at = ? WHERE tenant_id = ? AND phone = ? AND role = 'ADMIN'",
                        row.get("phone_verified_at"), tenantId, dto.getContactPhone());
            }
            cooperation.initialize(tenantId,review.mode(),review.terms());
        }
        db.update("""
                UPDATE t_cooperation_application SET status=?,tenant_id=?,password_hash='',reviewed_by=?,reviewed_at=NOW()
                WHERE id=?
                """,review.approve()?"APPROVED":"REJECTED",tenantId,actor,id.toString());
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可审核机构注册");
    }
}

/**
 * 机构合作相关接口：公开的入驻申请入口 + 平台侧的审核、合作变更、返点结算与学生开通。
 * <p>
 * {@code /api/tenant/register}、{@code /api/tenant/register/status} 是免登录接口，只按 IP 与手机号限流，
 * 因此不要把查询类敏感信息放进来；{@code /api/saas/cooperation/**} 与 {@code /api/billing/cooperation/**}
 * 在安全配置中限定为超级管理员。
 */
@RestController
@RequiredArgsConstructor
class CooperationController {
    private final CooperationRegistration registrations;
    private final CooperationService cooperation;
    private final BillingService billing;
    private final AuthLimits limits;

    /**
     * 机构入驻申请的公开入口（免登录）。
     * <p>
     * 限流：同一 IP 10 分钟 60 次尝试、1 小时最多 8 份成功申请、同一手机号 24 小时最多 4 份成功申请，
     * 超出即返回业务异常提示稍后再试。
     * <p>
     * 副作用：写库新增 t_cooperation_application（密码只存 BCrypt 哈希，并记录短信验证通过时间），
     * 返回申请回执供后续查询；同一手机号已有待审申请时抛出业务异常。
     *
     * @param application 申请表单（机构名称、联系手机/邮箱、管理员账号与密码、合作意向、短信验证码）
     * @param request     当前请求，仅用于取客户端 IP 做限流
     * @return 申请回执
     */
    @PostMapping("/api/tenant/register")
    public Result<Receipt> register(@Valid @RequestBody CooperationRegistration.Application application, HttpServletRequest request) {
        limits.check("cooperation-register-attempt-ip", request.getRemoteAddr(), 60, 600);
        UUID receipt = limits.countSuccessful("cooperation-register-ip", request.getRemoteAddr(), 8, 3600,
                "当前网络一小时内已提交 8 份机构申请，请稍后再试",
                () -> limits.countSuccessful("cooperation-register-phone", application.contactPhone(), 4, 86400,
                        "该手机号 24 小时内已提交 4 份机构申请，请稍后再试",
                        () -> registrations.apply(application)));
        return Result.success(new Receipt(receipt));
    }

    public record Receipt(UUID receipt) {}
    public record ApplicantStatus(String status) {}

    /**
     * 按回执查询申请审核状态（免登录，供机构轮询）。
     * <p>
     * 限流：同一 IP 10 分钟 30 次。只读，不写库；回执不存在时返回失败结果而非抛异常。
     *
     * @param request 只含回执的请求体
     * @param servlet 当前请求，仅用于取客户端 IP 做限流
     * @return 申请状态（PENDING/APPROVED/REJECTED）
     */
    @PostMapping("/api/tenant/register/status")
    public Result<ApplicantStatus> status(@RequestBody Receipt request, HttpServletRequest servlet) {
        limits.check("cooperation-status-ip", servlet.getRemoteAddr(), 30, 600);
        String state = registrations.status(request.receipt());
        if (state == null) return Result.fail("未找到申请，请核对回执");
        return Result.success(new ApplicantStatus(state));
    }

    /**
     * 待审核的机构入驻申请列表（最多 100 条）。
     * <p>
     * 仅超级管理员可调用；只读，不写库。
     *
     * @return 待处理申请
     * @throws BusinessException 非超级管理员
     */
    @GetMapping("/api/saas/cooperation/applications")
    public Result<List<CooperationRegistration.Row>> queue() { return Result.success(registrations.queue()); }

    /**
     * 审核机构入驻申请（通过或拒绝）。
     * <p>
     * 仅超级管理员可调用，审批动作不可逆且只处理 PENDING 申请。通过时校验合作模式与条款
     * （LEGACY/GENERAL/DEEP；GENERAL 需平台已发布套餐），创建机构与管理员账号、初始化合作数据，
     * 并把申请里的手机验证时间同步到管理员账号；DEEP 模式免订阅费、按学生月数结算。
     * <p>
     * 副作用：写库开通机构与账号、初始化合作数据、回写申请状态/机构 ID/审核人/审核时间并清空密码哈希。
     *
     * @param id     申请回执
     * @param review 审核结果与开通参数（模式、套餐、条款）
     * @return 空结果
     * @throws BusinessException 非超级管理员；未选择审核结果；申请不存在或已审核；条款或套餐不合法；
     *                           管理员手机号已被占用
     */
    @PutMapping("/api/saas/cooperation/applications/{id}")
    public Result<Void> review(@PathVariable UUID id,@RequestBody CooperationRegistration.Review review) {
        registrations.review(id,review,billing.currentUser());
        return Result.success();
    }

    /**
     * 变更机构的合作模式与条款（LEGACY/GENERAL/DEEP）。
     * <p>
     * 仅超级管理员可调用。副作用：写库更新机构合作配置；DEEP 模式免订阅费、按学生月数结算，
     * 模式与条款口径由 CooperationService 统一校验，变更后返点与结算规则随之生效。
     *
     * @param id     机构 ID
     * @param change 目标模式与合作条款
     * @return 空结果
     * @throws BusinessException 非超级管理员或条款校验不通过
     */
    @PutMapping("/api/saas/cooperation/institutions/{id}")
    public Result<Void> change(@PathVariable Long id,@RequestBody CooperationService.Change change) {
        cooperation.change(id, change);
        return Result.success();
    }

    /**
     * 待结算的机构合作返点列表。
     * <p>
     * 仅超级管理员可调用；只读，不写库。返点的产生与比例由机构合作条款决定，审批与结算权限只开放给超级管理员。
     *
     * @return 待结算返点（订单、机构、实付与返点金额）
     * @throws BusinessException 非超级管理员
     */
    @GetMapping("/api/saas/cooperation/rebates")
    public Result<List<CooperationService.PlatformRebate>> rebates() { return Result.success(cooperation.pendingRebates()); }

    /**
     * 确认结算一条返点记录。
     * <p>
     * 仅超级管理员可调用（返点结算与审批不开放给机构侧）。副作用：写库把该返点置为已结算并记录操作人与时间，
     * 结算不可重复执行。
     *
     * @param id 返点记录 ID
     * @return 空结果
     * @throws BusinessException 非超级管理员，或返点记录不存在/已结算
     */
    @PutMapping("/api/saas/cooperation/rebates/{id}")
    public Result<Void> settleRebate(@PathVariable UUID id) {
        cooperation.settleRebate(id, billing.currentUser());
        return Result.success();
    }

    /**
     * 机构合作总览：当前合作设置、学生开通记录与返点流水。
     * <p>
     * 仅超级管理员可调用；只读，不写库。
     *
     * @return 合作总览
     * @throws BusinessException 非超级管理员
     */
    @GetMapping("/api/billing/cooperation")
    public Result<CooperationService.Overview> overview() { return Result.success(cooperation.overview()); }

    /**
     * 为指定学生开通若干个月的合作权益。
     * <p>
     * 仅超级管理员可调用；限流：同一操作人 60 秒内最多 60 次。
     * 副作用：写库新增学生权益记录并延长可用期，影响该生后续按学生月数结算与返点计算。
     *
     * @param grant 学生 ID 与开通月数
     * @return 空结果
     * @throws BusinessException 非超级管理员、触发限流或参数不合法
     */
    @PostMapping("/api/billing/cooperation/grants")
    public Result<Void> grant(@RequestBody CooperationService.Grant grant) {
        limits.check("cooperation-grants",billing.currentUser().toString(),60,60);
        cooperation.grant(grant,billing.currentUser());
        return Result.success();
    }
}
