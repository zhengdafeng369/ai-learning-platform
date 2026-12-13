package com.ai.learning.modules.auth.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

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

    public static final class LimitExceeded extends RuntimeException {
        public LimitExceeded() {
            this("操作过于频繁，请稍后再试");
        }

        public LimitExceeded(String message) {
            super(message);
        }
    }

    public void check(String action, String subject, int limit, int seconds) {
        String key = "auth:limit:" + action + ":" + AuthSessions.fingerprint(subject);
        Long count = redis.execute(INCREMENT, List.of(key), Integer.toString(seconds));
        if (count == null || count > limit) throw new LimitExceeded();
    }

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
