package com.ai.learning.modules.billing;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

/**
 * 收费管理接口（{@code /api/billing/**}）。
 * <p>
 * 除 {@code /me}、{@code /members}（GET）与充值相关接口外，其余路径在安全配置里都限定为超级管理员，
 * 服务层再用 {@code requirePlatform()} 复核，两层校验都要保留。
 * 接口只做参数透传与权限前置，业务规则与事务在 {@code BillingService} 及其拆分出的组件中。
 */
@RestController
@RequestMapping("/api/billing")
@RequiredArgsConstructor
public class BillingController extends BaseController {
    private final BillingService billing;
    private final BillingDefaults defaults;

    /** 读取平台默认收费设置（规则 + 套餐 + 一般合作的首单条件）。 */
    @GetMapping("/platform-defaults")
    public Result<BillingDefaults.Defaults> platformDefaults() {
        return success(defaults.read());
    }

    /** 发布平台层面的收费默认设置，仅超级管理员可调用。 */
    @PutMapping("/platform-defaults/{audience}")
    public Result<Void> publishDefaults(@PathVariable String audience, @RequestBody BillingDefaults.Publication publication) {
        if (!TenantContext.isPlatformAdmin())
            throw new BusinessException("仅超级管理员可管理平台收费默认设置");
        return publishConfiguration(audience, publication);
    }

    /** 发布指定范围的收费规则与套餐；已产生的订单与权益不受影响。 */
    @PutMapping("/configuration/{audience}")
    public Result<Void> publishConfiguration(@PathVariable String audience, @RequestBody BillingDefaults.Publication publication) {
        defaults.publish(audience, publication);
        return success();
    }

    /** 保存深度合作的三档预购月价草稿，仅作记录，不改变机构当前的实际结算价。 */
    @PutMapping("/platform-defaults/deep-prices")
    public Result<Void> saveDeepPriceDraft(@RequestBody List<BigDecimal> prices) {
        defaults.saveDeepPrices(prices);
        return success();
    }

    /** 当前登录用户自己的会员状态，前端据此展示到期提示。 */
    @GetMapping("/me")
    public Result<BillingService.Access> me() {
        return success(billing.access(billing.currentUser(), TenantContext.getTenantId(), TenantContext.getTenantName()));
    }

    /** 读取指定对象类型当前生效的收费规则。 */
    @GetMapping("/policy/{audience}")
    public Result<BillingService.Policy> policy(@PathVariable String audience) {
        return success(billing.managedPolicy(audience));
    }

    /** 保存收费规则，范围由当前管理员的权限决定。 */
    @PutMapping("/policy/{audience}")
    public Result<Void> savePolicy(@PathVariable String audience, @RequestBody BillingService.Policy policy) {
        billing.savePolicy(audience, policy);
        return success();
    }

    /** 按名称关键字搜索可收费对象，并带出实付月价与可选套餐。 */
    @GetMapping("/targets/{audience}")
    public Result<List<BillingService.Target>> targets(@PathVariable String audience,
                                                        @RequestParam(defaultValue = "") String query) {
        return success(billing.targets(audience, query));
    }

    /** 设置或取消单个对象的免收费标记。 */
    @PutMapping("/targets/{audience}/{id}/exemption")
    public Result<Void> exemption(@PathVariable String audience, @PathVariable Long id, @RequestParam boolean enabled) {
        billing.setExempt(audience, id, enabled);
        return success();
    }

    /** 人工登记线下转账到账，凭证号重复时按幂等处理不重复入账。 */
    @PostMapping("/targets/{audience}/{id}/payments")
    public Result<Void> pay(@PathVariable String audience, @PathVariable Long id,
                            @RequestBody BillingService.PaymentCommand command) {
        billing.recordPayment(audience, id, command);
        return success();
    }

    /** 查询缴费流水，按登记时间倒序。 */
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

    /** 查询当前仍有效的临时试用，平台管理员使用。 */
    @GetMapping("/trial-grants")
    public Result<List<BillingService.TrialGrant>> trialGrants() {
        return success(billing.trialGrants());
    }

    /** 发放临时试用，到期日取请求中的日期，当天仍然有效。 */
    @PostMapping("/trial-grants/{audience}/{id}")
    public Result<Void> grantTrial(@PathVariable String audience, @PathVariable Long id,
                                   @RequestBody TrialRequest request) {
        billing.grantTrial(audience, id, request == null ? null : request.expiresAt());
        return success();
    }

    /** 撤销临时试用，立即恢复按收费规则判定。 */
    @DeleteMapping("/trial-grants/{audience}/{id}")
    public Result<Void> revokeTrial(@PathVariable String audience, @PathVariable Long id) {
        billing.revokeTrial(audience, id);
        return success();
    }
}
