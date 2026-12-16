package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 短信验证码的发送与核销，以及短信通道运行模式（真实发送 / 暂停 / 本地模拟）的开关。
 *
 * <p>验证码由阿里云号码认证服务生成和校验，本地只在 Redis 里保存一次性 nonce：
 * 校验成功会用 Lua 脚本原子删除，因此同一个验证码不能用第二次；nonce 5 分钟过期。
 * 发送前先按 IP、手机号分钟级、手机号日级和全站小时预算四道限流，任一超限即拒绝。
 * 三种模式：LIVE 真实下发；DISABLED 所有验证码接口直接报「已暂停」；SIMULATED 仅在本地开发时
 * 免短信放行（verify 返回 null，调用方据此跳过校验）。模式优先取数据库运行开关，其次取配置项。
 */
@Service
@RequiredArgsConstructor
public class PhoneChallenges {
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """, Long.class);
    private final AliyunPhoneVerification provider;
    private final AuthLimits limits;
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;

    @Value("${auth.sms.enabled:true}")
    private boolean smsEnabled = true;

    @Value("${auth.sms.local-switch:false}")
    private boolean localSwitch;

    /**
     * 只做发送前的额度预占与限流，不真正发短信。
     *
     * <p>限流规则：同 IP 10 分钟 8 次、同手机号 1 分钟 1 次、同手机号 24 小时 5 次、全站 1 小时 100 条。
     *
     * @throws BusinessException 短信服务已暂停或通道未配置
     * @throws AuthLimits.LimitExceeded 触发任一限流
     */
    public void reserve(String phone, String ip) {
        if (!canSend()) return;
        provider.requireConfigured();
        limits.check("sms-ip", ip, 8, 600);
        limits.check("sms-phone-minute", phone, 1, 60);
        limits.check("sms-phone-day", phone, 5, 86400);
        limits.check("sms-budget", "all", 100, 3600);
    }

    /**
     * 先限流再下发验证码；模拟模式下不做任何动作。
     */
    public void send(String phone, String scope, String ip) {
        reserve(phone, ip);
        deliver(phone, scope);
    }

    /**
     * 真正调用短信通道下发，并把本次 nonce 写入 Redis（5 分钟）。scope 用于隔离用途
     * （注册、找回密码、换绑手机），同一手机号不同用途的验证码互不覆盖。
     *
     * @throws BusinessException 短信服务已暂停或通道未配置/发送失败
     */
    public void deliver(String phone, String scope) {
        if (!canSend()) return;
        String nonce = UUID.randomUUID().toString();
        provider.send(phone, nonce);
        redis.opsForValue().set(key(phone, scope), nonce, Duration.ofMinutes(5));
    }

    public enum Mode { LIVE, DISABLED, SIMULATED }

    /**
     * 当前生效的短信模式：数据库运行开关优先（管理端可即时暂停），未设置时回退到配置项与本地开关文件。
     */
    public Mode mode() {
        var configured = db.queryForList("SELECT enabled FROM t_sms_runtime_settings WHERE id=1", Boolean.class);
        if (!configured.isEmpty()) return Boolean.TRUE.equals(configured.get(0)) ? Mode.LIVE : Mode.DISABLED;
        if (smsEnabled || (localSwitch && localSwitchFilePresent())) return Mode.LIVE;
        return localSwitch ? Mode.SIMULATED : Mode.DISABLED;
    }

    /** 本机真实短信开关文件；独立成方法便于测试排除本机文件影响。 */
    boolean localSwitchFilePresent() {
        return Files.isRegularFile(Path.of(".sms-local.enabled"));
    }

    /**
     * 管理端开关短信通道，落库到单行运行设置表（幂等 upsert），返回切换后的模式。
     *
     * @param userId 操作人，仅用于审计
     * @throws BusinessException 开启时短信通道未配置
     */
    public Mode setEnabled(boolean enabled, long userId) {
        if (enabled) provider.requireConfigured();
        db.update("""
                INSERT INTO t_sms_runtime_settings (id, enabled, updated_by) VALUES (1, ?, ?)
                ON DUPLICATE KEY UPDATE enabled=?, updated_by=?, updated_at=CURRENT_TIMESTAMP
                """, enabled, userId, enabled, userId);
        return enabled ? Mode.LIVE : Mode.DISABLED;
    }

    /**
     * 注册流程是否需要短信验证码（只有真实发送模式才需要）。
     */
    public boolean registrationRequiresSms() {
        return mode() == Mode.LIVE;
    }

    /**
     * 注册场景校验验证码：需要短信时等同 {@link #verify}，否则跳过校验。
     *
     * @return 核验通过的时间戳，跳过校验时为 null（调用方据此决定是否回写 phone_verified_at）
     */
    public Timestamp verifyRegistration(String phone, String scope, String code) {
        return registrationRequiresSms() ? verify(phone, scope, code) : null;
    }

    /**
     * 非模拟模式（真实或暂停状态）都要求走验证码，用于判断账号是否必须先验证手机号。
     */
    public boolean requiresSms() {
        return mode() != Mode.SIMULATED;
    }

    /**
     * 校验短信服务当前可用，已暂停时抛异常，供需要短信的接口在入口处快速失败。
     */
    public void requireAvailable() {
        requireAvailable(mode());
    }

    private static void requireAvailable(Mode currentMode) {
        if (currentMode == Mode.DISABLED) throw new BusinessException("短信验证码服务已暂停");
    }

    private boolean canSend() {
        return switch (mode()) {
            case LIVE -> true;
            case SIMULATED -> false;
            case DISABLED -> throw new BusinessException("短信验证码服务已暂停");
        };
    }

    /**
     * 核销验证码：必须是 6 位数字，同一手机号+用途 5 分钟内最多错 5 次；核验通过后原子删除 nonce，
     * 保证一次性。模拟模式直接返回 null 视为通过。
     *
     * @return 核验通过的时间戳；模拟模式返回 null
     * @throws BusinessException 服务暂停、格式不对、验证码错误/已用过/已过期、尝试次数过多
     */
    public Timestamp verify(String phone, String scope, String code) {
        Mode currentMode = mode();
        requireAvailable(currentMode);
        if (code == null || !code.matches("[0-9]{6}"))
            throw new BusinessException("请输入六位数字短信验证码");

        // 模拟模式只在本地配置且管理端没有设置时生效。
        if (currentMode == Mode.SIMULATED) return null;
        String key = key(phone, scope);
        limits.check("sms-check", key, 5, 300);
        String nonce = redis.opsForValue().get(key);
        if (nonce == null || !provider.check(phone, nonce, code)
                || !Long.valueOf(1).equals(redis.execute(CONSUME, List.of(key), nonce)))
            throw new BusinessException("短信验证码无效或已过期，请重新获取");
        return Timestamp.from(Instant.now());
    }

    private String key(String phone, String scope) {
        return "auth:sms:" + AuthSessions.fingerprint(scope + ":" + phone);
    }
}
