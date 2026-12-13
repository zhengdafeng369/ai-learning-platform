package com.ai.learning.modules.billing;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.auth.service.AuthLimits;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/billing/recharge")
@RequiredArgsConstructor
public class RechargeController {
    private final RechargeService recharge;
    private final BillingService billing;
    private final AuthLimits limits;

    @GetMapping("/mine")
    public Result<RechargeService.Page> mine() {
        return Result.success(recharge.mine());
    }

    @PostMapping("/mine")
    public Result<Void> submit(@RequestBody RechargeService.Submission submission, HttpServletRequest request) {
        limits.check("recharge-ip", request.getRemoteAddr(), 60, 600);
        limits.check("recharge-user", billing.currentUser().toString(), 10, 600);
        recharge.submit(submission);
        return Result.success();
    }

    @PostMapping("/mine/wallet")
    public Result<Void> walletTopup(@RequestBody RechargeService.Topup command, HttpServletRequest request) {
        limits.check("recharge-ip", request.getRemoteAddr(), 60, 600);
        limits.check("recharge-user", billing.currentUser().toString(), 10, 600);
        recharge.submitWalletTopup(command);
        return Result.success();
    }

    @PostMapping("/mine/bind-invite")
    public Result<Void> bindInvite(@RequestBody RechargeService.Submission command) {
        limits.check("bind-student-invite", billing.currentUser().toString(), 10, 600);
        recharge.bindInvite(command.inviteCode());
        return Result.success();
    }

    @PostMapping("/mine/invite-quote")
    public Result<RechargeService.InviteQuote> inviteQuote(@RequestBody RechargeService.Submission command) {
        limits.check("invite-quote",billing.currentUser().toString(),20,600);
        return Result.success(recharge.inviteQuote(command.inviteCode(),command.months()));
    }

    @PostMapping("/mine/student-months")
    public Result<Void> purchaseMonths(@RequestBody RechargeService.MonthPurchase command) {
        limits.check("student-month-purchase",billing.currentUser().toString(),10,600);
        recharge.purchaseMonths(command);
        return Result.success();
    }

    @GetMapping("/review-balance")
    public Result<java.math.BigDecimal> reviewBalance() {
        return Result.success(recharge.reviewBalance());
    }

    @GetMapping("/contact")
    public Result<RechargeService.Contact> contact() {
        return Result.success(recharge.managedContact());
    }

    @PutMapping("/contact")
    public Result<Void> saveContact(@RequestBody RechargeService.Contact contact) {
        recharge.saveContact(contact);
        return Result.success();
    }

    @GetMapping("/plans/{audience}")
    public Result<RechargeService.Publication> plans(@PathVariable String audience) {
        return Result.success(recharge.managedPlans(audience));
    }

    @PutMapping("/plans/{audience}")
    public Result<Void> publishPlans(@PathVariable String audience, @RequestBody RechargeService.Publication publication) {
        recharge.publishPlans(audience, publication);
        return Result.success();
    }

    @GetMapping("/pending")
    public Result<List<RechargeService.Order>> pending() {
        return Result.success(recharge.pending());
    }

    @PutMapping("/{id}/decision")
    public Result<Void> decide(@PathVariable UUID id, @RequestBody RechargeService.Decision decision) {
        limits.check("recharge-review", billing.currentUser().toString(), 60, 60);
        recharge.decide(id, decision);
        return Result.success();
    }
}
