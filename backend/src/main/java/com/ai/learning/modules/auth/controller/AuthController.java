package com.ai.learning.modules.auth.controller;


import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.auth.dto.LoginDTO;
import com.ai.learning.modules.billing.CooperationService;
import com.ai.learning.modules.auth.service.AuthService;
import com.ai.learning.modules.auth.service.AccountRecovery;
import com.ai.learning.modules.auth.service.AuthLimits;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.auth.vo.LoginVO;
import com.ai.learning.modules.auth.vo.TenantOptionVO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import com.ai.learning.modules.auth.service.LoginPhone;

@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    private final AccountRecovery recovery;
    private final AuthLimits limits;
    private final CooperationService cooperation;
    private final com.ai.learning.modules.billing.CooperationRegistration registrations;
    private final com.ai.learning.modules.auth.service.PhoneChallenges phones;

    @PostMapping("/login")
    public Result<LoginVO> login(@RequestBody LoginDTO dto, HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        limits.check("login-ip", ip, 60, 300);
        if (dto.getApplicationReceipt() != null) {
            var account = registrations.approvedAccount(dto.getApplicationReceipt());
            if (account == null) throw new BusinessException("该申请暂无可登录的管理员账号");
            dto.setPhone(account.phone());
            dto.setExpectedUserId(account.id());
        }
        String phone = LoginPhone.require(dto.getPhone());
        dto.setPhone(phone);
        String password = dto.getPassword();
        if (password == null || password.isEmpty() || password.length() > 255) {
            throw new BusinessException("手机号或密码不正确");
        }
        limits.check("login-account-ip", ip + ":" + phone, 10, 300);
        return Result.success(authService.login(dto));
    }

    @GetMapping("/registration-sms-required")
    public Result<Boolean> registrationSmsRequired() {
        return Result.success(phones.registrationRequiresSms());
    }

    @PostMapping("/register")
    public Result<Void> register(@RequestBody AccountRecovery.Registration data, HttpServletRequest request) {
        recovery.register(data, request.getRemoteAddr());
        return Result.success();
    }

    public record StudentInvitePreview(String institution, String mode) {}

    @GetMapping("/student-invite")
    public Result<StudentInvitePreview> studentInvite(@RequestParam String code, HttpServletRequest request) {
        limits.check("invite-preview-ip", request.getRemoteAddr(), 30, 60);
        var invite = cooperation.studentInvite(code.strip(), false);
        return Result.success(new StudentInvitePreview(invite.institution(), invite.mode()));
    }

    public record SmsRequest(String phone, String code, String password, String purpose) {}

    @PostMapping("/sms/code")
    public Result<Void> smsCode(@RequestBody SmsRequest data, HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        if ("reset".equals(data.purpose())) recovery.sendResetSms(data.phone(), ip);
        else if ("register".equals(data.purpose()) || "institution".equals(data.purpose()))
            phones.send(LoginPhone.require(data.phone()), data.purpose(), ip);
        else throw new BusinessException("不支持的验证用途");
        return Result.success();
    }

    @PostMapping("/password-reset/sms")
    public Result<Void> passwordResetSms(@RequestBody SmsRequest data, HttpServletRequest request) {
        recovery.resetSms(data.phone(), data.code(), data.password(), request.getRemoteAddr());
        return Result.success();
    }

    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request) {
        String token = request.getHeader("Authorization");
        String username = request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "unknown";


        try {
            if (token != null && token.startsWith("Bearer ")) authService.logout(token.substring(7));
            log.info("[登出请求] 登出成功，用户名: {}", username);
            return Result.success();
        } catch (Exception e) {
            log.error("[登出请求] 登出失败，用户名: {}, 原因: {}", username, e.getMessage(), e);
            throw e;
        }
    }
    /**
     * 获取可用机构列表（公开接口，注册时选择加入机构用）
     */
    @GetMapping("/tenant/list")
    @Operation(summary = "获取可用机构列表")
    public Result<List<TenantOptionVO>> getTenantList() {
        log.debug("[机构列表] 获取可用机构列表");
        List<TenantOptionVO> list = authService.getActiveTenantList();
        log.info("[机构列表] 获取成功，共 {} 个机构", list != null ? list.size() : 0);
        return Result.success(list);
    }
}