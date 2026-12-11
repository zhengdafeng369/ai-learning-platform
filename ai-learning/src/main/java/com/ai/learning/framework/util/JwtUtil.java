package com.ai.learning.framework.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

@Component
public class JwtUtil {

    private final SecretKey signingKey;
    private final long expire;

    public JwtUtil(@Value("${jwt.secret}") String secret, @Value("${jwt.expire:604800000}") long expire) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 64 || secret.isBlank()
                || secret.startsWith("abcdefghijklmnopqrstuvwxyz1234567890ABCDEFGHIJKLMNOPQRSTUVWXYZ")) {
            throw new IllegalStateException("必须配置至少 64 字节的非默认 JWT_SECRET");
        }
        if (expire <= 0) throw new IllegalStateException("JWT 有效期必须大于零");
        this.signingKey = Keys.hmacShaKeyFor(key);
        this.expire = expire;
    }

    /**
     * 获取签名密钥
     */
    private SecretKey getSigningKey() {
        return signingKey;
    }

    // ==================== 创建Token ====================

    /**
     * 创建Token（仅用户ID，兼容旧代码）
     */
    public String createToken(Long userId) {
        return createToken(userId, null, null);
    }

    /**
     * 创建Token（含用户ID + 租户ID + 角色）
     */
    public String createToken(Long userId, Long tenantId, String role) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        if (tenantId != null) {
            claims.put("tenantId", tenantId);
        }
        if (role != null) {
            claims.put("role", role);
        }

        return Jwts.builder()
                .setClaims(claims)
                .setSubject(String.valueOf(userId))
                .setId(java.util.UUID.randomUUID().toString())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + expire))
                .signWith(getSigningKey())
                .compact();
    }

    // ==================== 解析Token ====================

    /**
     * 解析Token
     */
    public Claims parseToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(getSigningKey())
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    /**
     * 获取用户ID
     */
    public Long getUserId(String token) {
        Claims claims = parseToken(token);
        Object userId = claims.get("userId");
        if (userId != null) {
            return Long.valueOf(userId.toString());
        }
        return Long.valueOf(claims.getSubject());
    }

    /**
     * 获取租户ID
     */
    public Long getTenantId(String token) {
        Claims claims = parseToken(token);
        Object tenantId = claims.get("tenantId");
        if (tenantId != null) {
            return Long.valueOf(tenantId.toString());
        }
        return null;
    }

    /**
     * 获取用户角色
     */
    public String getRole(String token) {
        Claims claims = parseToken(token);
        Object role = claims.get("role");
        if (role != null) {
            return role.toString();
        }
        return null;
    }

    // ==================== 验证Token ====================

    /**
     * 验证Token是否有效
     */
    public boolean validateToken(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 判断Token是否过期
     */
    public boolean isExpired(String token) {
        try {
            return parseToken(token).getExpiration().before(new Date());
        } catch (Exception e) {
            return true;
        }
    }
}