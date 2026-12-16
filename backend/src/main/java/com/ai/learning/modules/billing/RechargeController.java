package com.ai.learning.modules.billing;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.auth.service.AuthLimits;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;

/**
 * 充值/续费接口（{@code /api/billing/recharge/**}）。
 * <p>
 * 面向两类使用者：机构与个人走 {@code /mine} 系列自助提交转账申请，平台管理员走 {@code /pending} 与
 * {@code /decision} 审核。所有提交类接口都按 IP 与用户双重限流，避免刷单与凭证爆破。
 * 这些接口只做限流与透传，套餐计算、凭证占用与加款在 {@code RechargeService} 中完成。
 */
@RestController
@RequestMapping("/api/billing/recharge")
@RequiredArgsConstructor
public class RechargeController {
    private final RechargeService recharge;
    private final BillingService billing;
    private final AuthLimits limits;

    /** 当前用户的充值页数据：可购套餐、我的申请记录与收费联系方式。 */
    @GetMapping("/mine")
    public Result<RechargeService.Page> mine() {
        return Result.success(recharge.mine());
    }

    /** 提交线下转账充值申请，等待平台审核；按 IP 与用户双重限流。 */
    @PostMapping("/mine")
    public Result<Void> submit(@RequestBody RechargeService.Submission submission, HttpServletRequest request) {
        limits.check("recharge-ip", request.getRemoteAddr(), 60, 600);
        limits.check("recharge-user", billing.currentUser().toString(), 10, 600);
        recharge.submit(submission);
        return Result.success();
    }

    /** 提交机构钱包充值申请，审核通过后计入钱包余额。 */
    @PostMapping("/mine/wallet")
    public Result<Void> walletTopup(@RequestBody RechargeService.Topup command, HttpServletRequest request) {
        limits.check("recharge-ip", request.getRemoteAddr(), 60, 600);
        limits.check("recharge-user", billing.currentUser().toString(), 10, 600);
        recharge.submitWalletTopup(command);
        return Result.success();
    }

    /** 学生绑定机构邀请码，用于后续首单折扣；重复绑定会被拒绝。 */
    @PostMapping("/mine/bind-invite")
    public Result<Void> bindInvite(@RequestBody RechargeService.Submission command) {
        limits.check("bind-student-invite", billing.currentUser().toString(), 10, 600);
        recharge.bindInvite(command.inviteCode());
        return Result.success();
    }

    /** 按邀请码试算首单折后价格，仅用于展示，不产生任何记录。 */
    @PostMapping("/mine/invite-quote")
    public Result<RechargeService.InviteQuote> inviteQuote(@RequestBody RechargeService.Submission command) {
        limits.check("invite-quote",billing.currentUser().toString(),20,600);
        return Result.success(recharge.inviteQuote(command.inviteCode(),command.months()));
    }

    /** 深度合作机构采购学生月数，采购量与金额由平台定价表决定。 */
    @PostMapping("/mine/student-months")
    public Result<Void> purchaseMonths(@RequestBody RechargeService.MonthPurchase command) {
        limits.check("student-month-purchase",billing.currentUser().toString(),10,600);
        recharge.purchaseMonths(command);
        return Result.success();
    }

    /** 待审核订单的数量汇总，用于后台角标。 */
    @GetMapping("/review-balance")
    public Result<java.math.BigDecimal> reviewBalance() {
        return Result.success(recharge.reviewBalance());
    }

    /** 读取当前管理员范围的收费联系方式。 */
    @GetMapping("/contact")
    public Result<RechargeService.Contact> contact() {
        return Result.success(recharge.managedContact());
    }

    /** 保存当前管理员范围的收费联系方式，电话与邮箱至少填一项。 */
    @PutMapping("/contact")
    public Result<Void> saveContact(@RequestBody RechargeService.Contact contact) {
        recharge.saveContact(contact);
        return Result.success();
    }

    /** 读取已发布的套餐配置（期限、折扣与权益）。 */
    @GetMapping("/plans/{audience}")
    public Result<RechargeService.Publication> plans(@PathVariable String audience) {
        return Result.success(recharge.managedPlans(audience));
    }

    /** 发布套餐配置；权益部分仅超级管理员可配置。 */
    @PutMapping("/plans/{audience}")
    public Result<Void> publishPlans(@PathVariable String audience, @RequestBody RechargeService.Publication publication) {
        recharge.publishPlans(audience, publication);
        return Result.success();
    }

    /** 列出待审核的充值申请（平台管理员专用）。 */
    @GetMapping("/pending")
    public Result<List<RechargeService.Order>> pending() {
        return Result.success(recharge.pending());
    }

    /** 审核单笔充值申请：通过后加款并发放权益，拒绝只回写状态；审核动作按用户限流。 */
    @PutMapping("/{id}/decision")
    public Result<Void> decide(@PathVariable UUID id, @RequestBody RechargeService.Decision decision) {
        limits.check("recharge-review", billing.currentUser().toString(), 60, 60);
        recharge.decide(id, decision);
        return Result.success();
    }
}
