package com.ai.learning.modules.auth.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;

/**
 * 登录会话登记与校验：把 token 与「用户 ID + 密码指纹」绑定在 Redis，生命周期跟随 JWT 有效期。
 *
 * <p>校验时会回查数据库里的密码，因此改密码、停用账号（或逻辑删除）后，旧 token 立刻失效，
 * 不需要等 JWT 自然过期。Redis key 只存指纹，不落明文 token 与密码。
 */
@Service
@RequiredArgsConstructor
public class AuthSessions {
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;

    @Value("${jwt.expire:604800000}")
    private long lifetimeMs;

    private static String sessionKey(String token) {
        return "login:session:v2:" + fingerprint(token);
    }

    /**
     * 登录成功后登记会话；key 由 token 指纹派生，值为「用户 ID + 密码指纹」，过期时间与 JWT 一致。
     */
    public void create(String token, Long user, String passwordHash) {
        redis.opsForValue().set(sessionKey(token), user + ":" + fingerprint(passwordHash), Duration.ofMillis(lifetimeMs));
    }

    /**
     * 吊销单个 token 的会话（登出用），同时清理历史版本 key；token 为空时静默返回。
     */
    public void revoke(String token) {
        if (token == null || token.isBlank()) return;
        redis.delete(sessionKey(token));
        redis.delete("login:token:" + token);
    }

    /**
     * 判断 token 对指定用户是否仍然有效。
     *
     * <p>同时满足：会话存在、用户未被逻辑删除、会话里记录的密码指纹与库里当前密码一致。
     * 任一不满足返回 false（不抛异常），由过滤器决定按未登录处理。
     */
    public boolean valid(String token, Long user) {
        if (user == null || token == null || token.isBlank()) return false;
        String current = redis.opsForValue().get(sessionKey(token));
        // Existing sessions keep their original expiration. New tokens only use the digest key.
        String stored = current != null ? current : redis.opsForValue().get("login:token:" + token);
        if (stored == null) return false;
        return Boolean.TRUE.equals(db.query("""
                SELECT u.password
                FROM t_user u
                WHERE u.id = ? AND u.deleted = 0
                """, rs -> {
            if (!rs.next()) return false;
            return Objects.equals(stored, user + ":" + fingerprint(rs.getString("password")));
        }, user));
    }

    static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
