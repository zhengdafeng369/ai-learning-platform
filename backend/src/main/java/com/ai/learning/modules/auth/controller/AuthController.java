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

/**
 * 认证相关公开入口：登录、注册、短信验证码、找回密码/换绑手机、登出、机构下拉选项。
 *
 * <p>除登出外都不依赖登录态。登录成功返回 JWT（前端后续以 {@code Authorization: Bearer} 提交），
 * 服务端同时在 Redis 里登记会话，登出只吊销当前这一个 token，不影响同一账号的其他设备。
 * 所有入口都按 IP / 账号做了频次限制（见 {@link AuthLimits}），超限抛「操作过于频繁」。
 * 密码错误与账号不存在统一返回「手机号或密码不正确」，避免被用来探测手机号是否注册。
 * 本控制器不负责业务数据，登录后的租户隔离由 TenantContext 过滤器完成。
 */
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
    private final com.ai.learning.modules.permissions.StudentAccess studentAccess;

    /**
     * 手机号 + 密码登录。
     *
     * <p>限流三层：同 IP 5 分钟 60 次、同 IP+手机号 5 分钟 10 次。带入驻申请回执（applicationReceipt）时，
     * 服务端会用该申请对应的管理员账号覆盖手机号并锁定用户 ID，仅用于审批通过后首次登录。
     * 密码长度 >255 或为空时直接按「手机号或密码不正确」拒绝，避免无效哈希运算。
     *
     * @return 登录结果，含 JWT、角色、所属机构
     * @throws BusinessException 手机号格式不合法、凭据错误、账号停用、所属机构不存在或被禁用
     */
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

    /**
     * 注册是否需要短信验证码：短信处于真实发送（LIVE）状态时为 true，前端据此决定是否展示验证码输入框。
     */
    @GetMapping("/registration-sms-required")
    public Result<Boolean> registrationSmsRequired() {
        return Result.success(phones.registrationRequiresSms());
    }

    /**
     * 学生端总开关（A）是否开启：登录页据此决定是否展示「学生」注册身份，独立教师注册不受该开关影响。
     */
    @GetMapping("/student-registration-enabled")
    public Result<Boolean> studentRegistrationEnabled() {
        return Result.success(studentAccess.globalEnabled());
    }

    /**
     * 自助注册（独立学生 / 独立教师，或用机构邀请码注册为学生）。
     *
     * <p>同一事务内完成：校验邀请码、校验密码/邮箱/身份证、校验年级（必须是 12 个组合年级之一）、
     * 校验短信验证码，然后建账号并按角色补一条学生或教师档案。短信验证码只能用一次。
     *
     * @throws BusinessException 资料不合法、验证码无效、手机号或身份证已被占用
     */
    @PostMapping("/register")
    public Result<Void> register(@RequestBody AccountRecovery.Registration data, HttpServletRequest request) {
        recovery.register(data, request.getRemoteAddr());
        return Result.success();
    }

    /**
     * 学生邀请码预览：只返回机构名称与加入方式，不返回机构内部数据，供注册页展示「将加入哪个机构」。
     */
    public record StudentInvitePreview(String institution, String mode) {}

    /**
     * 机构邀请码预览（公开）。按 IP 限流，邀请码无效时抛业务异常。
     */
    @GetMapping("/student-invite")
    public Result<StudentInvitePreview> studentInvite(@RequestParam String code, HttpServletRequest request) {
        limits.check("invite-preview-ip", request.getRemoteAddr(), 30, 60);
        var invite = cooperation.studentInvite(code.strip(), false);
        return Result.success(new StudentInvitePreview(invite.institution(), invite.mode()));
    }

    /**
     * 短信验证码请求体；purpose 决定用途（register/institution 走注册验证码，reset 走找回密码），
     * code 与 password 只在找回密码确认时使用。
     */
    public record SmsRequest(String phone, String code, String password, String purpose) {}

    /**
     * 发送短信验证码。
     *
     * <p>按 IP、手机号分钟级/日级、全站预算分别限流；找回密码场景为避免暴露手机号是否注册，
     * 未注册或未验证手机号的请求不会真的下发短信，但返回结果一致。
     *
     * @throws BusinessException 用途不支持、手机号格式不合法、发送过于频繁或短信服务已暂停
     */
    @PostMapping("/sms/code")
    public Result<Void> smsCode(@RequestBody SmsRequest data, HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        if ("reset".equals(data.purpose())) recovery.sendResetSms(data.phone(), ip);
        else if ("register".equals(data.purpose()) || "institution".equals(data.purpose()))
            phones.send(LoginPhone.require(data.phone()), data.purpose(), ip);
        else throw new BusinessException("不支持的验证用途");
        return Result.success();
    }

    /**
     * 用短信验证码重置密码（未登录场景）。
     *
     * <p>会校验验证码、密码强度与账号状态，更新语句额外比对当前密码哈希，密码在提交期间被改过则失败；
     * 验证码校验次数有上限，失败统一提示「验证码无效或已过期」。
     */
    @PostMapping("/password-reset/sms")
    public Result<Void> passwordResetSms(@RequestBody SmsRequest data, HttpServletRequest request) {
        recovery.resetSms(data.phone(), data.code(), data.password(), request.getRemoteAddr());
        return Result.success();
    }

    /**
     * 活跃续期（前端心跳）：只在用户真实操作后调用，用于重置服务端会话的闲置计时。
     *
     * <p>未带 token 或服务端会话已闲置过期时返回 401，前端据此清理登录态，
     * 这就是闲置超时的强制生效点。后台轮询不走这个接口，所以不会续期。
     */
    @PostMapping("/touch")
    public Result<Void> touch(HttpServletRequest request) {
        String token = request.getHeader("Authorization");
        if (token != null && token.startsWith("Bearer ")) authService.touch(token.substring(7));
        return Result.success();
    }

    /**
     * 登出：吊销请求头里携带的这个 token 对应的服务端会话。
     *
     * <p>未带 Bearer 头时直接返回成功（幂等），便于前端无论如何都能清本地状态。
     */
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