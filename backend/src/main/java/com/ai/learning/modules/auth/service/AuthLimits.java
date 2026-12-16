package com.ai.learning.modules.auth.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * 基于 Redis 的固定窗口频次限制，登录、注册、发短信、改密、换绑手机共用。
 *
 * <p>{@link #check} 是「尝试计数」：窗口内每调用一次加 1，超过 limit 即抛 {@link LimitExceeded}；
 * {@link #countSuccessful} 是「成功配额」：只有真正成功才保留占位，业务抛异常会释放额度，
 * 因此不会被失败重试白白耗尽。key 一律对副本体做 SHA-256 指纹，避免手机号明文落 Redis。
 * 依赖 Redis 可用；Redis 异常时 {@link #countSuccessful} 会转成业务异常而不是放行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthLimits {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            local clock = redis.call('TIME')
            local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - tonumber(ARGV[1]))
            if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return 0 end
            redis.call('ZADD', KEYS[1], now, ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    /**
     * 限流异常，由全局异常处理器统一转成 HTTP 429 并原样透出 message。
     */
    public static final class LimitExceeded extends RuntimeException {
        public LimitExceeded() {
            this("操作过于频繁，请稍后再试");
        }

        public LimitExceeded(String message) {
            super(message);
        }
    }

    /**
     * 计数式限流：窗口 seconds 内允许 limit 次，第一次计数时设置过期，窗口结束后自然清零。
     *
     * @param action  规则名，参与 key 组成（如 login-ip）
     * @param subject 限流对象（IP、手机号、账号等）
     * @throws LimitExceeded 超出次数
     */
    public void check(String action, String subject, int limit, int seconds) {
        String key = "auth:limit:" + action + ":" + AuthSessions.fingerprint(subject);
        Long count = redis.execute(INCREMENT, List.of(key), Integer.toString(seconds));
        if (count == null || count > limit) throw new LimitExceeded();
    }

    /**
     * 成功配额式限流：先用有序集合预占一个名额再执行 operation，operation 失败则释放该名额。
     *
     * @param message 超限时抛给前端的提示语
     * @throws LimitExceeded 窗口内成功次数已达上限
     * @throws com.ai.learning.framework.exception.BusinessException Redis 不可用、无法确认配额时
     */
    public <T> T countSuccessful(String action, String subject, int limit, int seconds,
                                 String message, Supplier<T> operation) {
        String key = "auth:success-limit:" + action + ":" + AuthSessions.fingerprint(subject);
        String reservation = UUID.randomUUID().toString();
        Long accepted = redis.execute(RESERVE, List.of(key), Long.toString(seconds * 1000L),
                Integer.toString(limit), reservation);
        if (accepted == null) {
            throw new com.ai.learning.framework.exception.BusinessException("暂时无法检查注册额度，请稍后再试");
        }
        if (accepted != 1L) {
            log.info("注册提交额度已用完 rule={}", action);
            throw new LimitExceeded(message);
        }
        try {
            return operation.get();
        } catch (RuntimeException failure) {
            try {
                redis.opsForZSet().remove(key, reservation);
            } catch (RuntimeException releaseFailure) {
                log.warn("释放注册额度失败 rule={}", action);
            }
            throw failure;
        }
    }
}
