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

    public void reserve(String phone, String ip) {
        if (!canSend()) return;
        provider.requireConfigured();
        limits.check("sms-ip", ip, 8, 600);
        limits.check("sms-phone-minute", phone, 1, 60);
        limits.check("sms-phone-day", phone, 5, 86400);
        limits.check("sms-budget", "all", 100, 3600);
    }

    public void send(String phone, String scope, String ip) {
        reserve(phone, ip);
        deliver(phone, scope);
    }

    public void deliver(String phone, String scope) {
        if (!canSend()) return;
        String nonce = UUID.randomUUID().toString();
        provider.send(phone, nonce);
        redis.opsForValue().set(key(phone, scope), nonce, Duration.ofMinutes(5));
    }

    public enum Mode { LIVE, DISABLED, SIMULATED }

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

    public Mode setEnabled(boolean enabled, long userId) {
        if (enabled) provider.requireConfigured();
        db.update("""
                INSERT INTO t_sms_runtime_settings (id, enabled, updated_by) VALUES (1, ?, ?)
                ON DUPLICATE KEY UPDATE enabled=?, updated_by=?, updated_at=CURRENT_TIMESTAMP
                """, enabled, userId, enabled, userId);
        return enabled ? Mode.LIVE : Mode.DISABLED;
    }

    public boolean registrationRequiresSms() {
        return mode() == Mode.LIVE;
    }

    public Timestamp verifyRegistration(String phone, String scope, String code) {
        return registrationRequiresSms() ? verify(phone, scope, code) : null;
    }

    public boolean requiresSms() {
        return mode() != Mode.SIMULATED;
    }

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
