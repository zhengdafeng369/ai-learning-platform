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

    public ApprovedAccount approvedAccount(UUID receipt) {
        return db.query("""
                SELECT u.id, u.phone FROM t_cooperation_application a
                JOIN t_user u ON u.tenant_id=a.tenant_id AND u.phone=a.phone
                WHERE a.id=? AND a.status='APPROVED' AND u.role='ADMIN' AND u.deleted=0
                """, row -> row.next() ? new ApprovedAccount(row.getLong(1), row.getString(2)) : null,
                receipt.toString());
    }

    public String status(UUID receipt) {
        if (receipt == null) throw new BusinessException("请填写有效的申请回执");
        return db.query("SELECT status FROM t_cooperation_application WHERE id=?",
                row -> row.next() ? row.getString(1) : null, receipt.toString());
    }

    public List<Row> queue() {
        requirePlatform();
        return db.query("""
                SELECT id,tenant_name,phone,email,admin_name,intention,status,created_at
                FROM t_cooperation_application WHERE status='PENDING' ORDER BY created_at,id LIMIT 100
                """,(rs,n) -> new Row(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7),rs.getObject(8,LocalDateTime.class)));
    }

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

@RestController
@RequiredArgsConstructor
class CooperationController {
    private final CooperationRegistration registrations;
    private final CooperationService cooperation;
    private final BillingService billing;
    private final AuthLimits limits;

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

    @PostMapping("/api/tenant/register/status")
    public Result<ApplicantStatus> status(@RequestBody Receipt request, HttpServletRequest servlet) {
        limits.check("cooperation-status-ip", servlet.getRemoteAddr(), 30, 600);
        String state = registrations.status(request.receipt());
        if (state == null) return Result.fail("未找到申请，请核对回执");
        return Result.success(new ApplicantStatus(state));
    }

    @GetMapping("/api/saas/cooperation/applications")
    public Result<List<CooperationRegistration.Row>> queue() { return Result.success(registrations.queue()); }

    @PutMapping("/api/saas/cooperation/applications/{id}")
    public Result<Void> review(@PathVariable UUID id,@RequestBody CooperationRegistration.Review review) {
        registrations.review(id,review,billing.currentUser());
        return Result.success();
    }

    @PutMapping("/api/saas/cooperation/institutions/{id}")
    public Result<Void> change(@PathVariable Long id,@RequestBody CooperationService.Change change) {
        cooperation.change(id, change);
        return Result.success();
    }

    @GetMapping("/api/saas/cooperation/rebates")
    public Result<List<CooperationService.PlatformRebate>> rebates() { return Result.success(cooperation.pendingRebates()); }

    @PutMapping("/api/saas/cooperation/rebates/{id}")
    public Result<Void> settleRebate(@PathVariable UUID id) {
        cooperation.settleRebate(id, billing.currentUser());
        return Result.success();
    }

    @GetMapping("/api/billing/cooperation")
    public Result<CooperationService.Overview> overview() { return Result.success(cooperation.overview()); }

    @PostMapping("/api/billing/cooperation/grants")
    public Result<Void> grant(@RequestBody CooperationService.Grant grant) {
        limits.check("cooperation-grants",billing.currentUser().toString(),60,60);
        cooperation.grant(grant,billing.currentUser());
        return Result.success();
    }
}
