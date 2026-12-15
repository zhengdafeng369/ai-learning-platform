package com.ai.learning.modules.billing;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/billing")
@RequiredArgsConstructor
public class BillingController extends BaseController {
    private final BillingService billing;
    private final BillingDefaults defaults;

    @GetMapping("/platform-defaults")
    public Result<BillingDefaults.Defaults> platformDefaults() {
        return success(defaults.read());
    }

    @PutMapping("/platform-defaults/{audience}")
    public Result<Void> publishDefaults(@PathVariable String audience, @RequestBody BillingDefaults.Publication publication) {
        if (!TenantContext.isPlatformAdmin())
            throw new BusinessException("仅超级管理员可管理平台收费默认设置");
        return publishConfiguration(audience, publication);
    }

    @PutMapping("/configuration/{audience}")
    public Result<Void> publishConfiguration(@PathVariable String audience, @RequestBody BillingDefaults.Publication publication) {
        defaults.publish(audience, publication);
        return success();
    }

    @PutMapping("/platform-defaults/deep-prices")
    public Result<Void> saveDeepPriceDraft(@RequestBody List<BigDecimal> prices) {
        defaults.saveDeepPrices(prices);
        return success();
    }

    @GetMapping("/me")
    public Result<BillingService.Access> me() {
        return success(billing.access(billing.currentUser(), TenantContext.getTenantId(), TenantContext.getTenantName()));
    }

    @GetMapping("/policy/{audience}")
    public Result<BillingService.Policy> policy(@PathVariable String audience) {
        return success(billing.managedPolicy(audience));
    }

    @PutMapping("/policy/{audience}")
    public Result<Void> savePolicy(@PathVariable String audience, @RequestBody BillingService.Policy policy) {
        billing.savePolicy(audience, policy);
        return success();
    }

    @GetMapping("/targets/{audience}")
    public Result<List<BillingService.Target>> targets(@PathVariable String audience,
                                                        @RequestParam(defaultValue = "") String query) {
        return success(billing.targets(audience, query));
    }

    @PutMapping("/targets/{audience}/{id}/exemption")
    public Result<Void> exemption(@PathVariable String audience, @PathVariable Long id, @RequestParam boolean enabled) {
        billing.setExempt(audience, id, enabled);
        return success();
    }

    @PostMapping("/targets/{audience}/{id}/payments")
    public Result<Void> pay(@PathVariable String audience, @PathVariable Long id,
                            @RequestBody BillingService.PaymentCommand command) {
        billing.recordPayment(audience, id, command);
        return success();
    }

    @GetMapping("/payments")
    public Result<List<BillingService.Payment>> payments() {
        return success(billing.payments());
    }

    /** 只读：本机构成员的会员概览。机构管理员只能看自己机构，平台管理员需传 tenantId。 */
    @GetMapping("/members")
    public Result<BillingService.MemberOverview> members(@RequestParam(required = false) Long tenantId,
                                                         @RequestParam(required = false) String query) {
        return success(billing.members(tenantId, query));
    }

    /** 临时试用只保存到期日，到期前由 access() 按「临时试用」放行。 */
    public record TrialRequest(java.time.LocalDate expiresAt) {}

    @GetMapping("/trial-grants")
    public Result<List<BillingService.TrialGrant>> trialGrants() {
        return success(billing.trialGrants());
    }

    @PostMapping("/trial-grants/{audience}/{id}")
    public Result<Void> grantTrial(@PathVariable String audience, @PathVariable Long id,
                                   @RequestBody TrialRequest request) {
        billing.grantTrial(audience, id, request == null ? null : request.expiresAt());
        return success();
    }

    @DeleteMapping("/trial-grants/{audience}/{id}")
    public Result<Void> revokeTrial(@PathVariable String audience, @PathVariable Long id) {
        billing.revokeTrial(audience, id);
        return success();
    }
}
