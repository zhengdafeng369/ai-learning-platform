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

    public void create(String token, Long user, String passwordHash) {
        redis.opsForValue().set(sessionKey(token), user + ":" + fingerprint(passwordHash), Duration.ofMillis(lifetimeMs));
    }

    public void revoke(String token) {
        if (token == null || token.isBlank()) return;
        redis.delete(sessionKey(token));
        redis.delete("login:token:" + token);
    }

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
