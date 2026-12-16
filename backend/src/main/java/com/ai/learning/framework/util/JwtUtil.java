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

/**
 * JWT 签发与解析工具。
 * <p>
 * 登录令牌在 claims 中携带 userId、tenantId、role，有效期由 {@code jwt.expire} 决定（默认 7 天，毫秒）；
 * 身份与机构信息随令牌下发，因此改角色或换机构后旧令牌仍带旧值，需要靠服务端会话校验（登录态白名单）兜底。
 * <p>
 * 约束：签名密钥必须通过 {@code jwt.secret} 注入且不少于 64 字节，沿用示例默认值时启动直接失败；
 * 有效期必须为正数。{@link #validateToken(String)} 会吞掉所有异常只返回布尔值，需要区分过期/被篡改时改用
 * {@link #parseToken(String)}。
 * <p>
 * 另外提供家长报告只读分享令牌：以 {@code type=report-share} 与登录令牌区分，只能读取指定学生与周期的报告，
 * 有效期 7–90 天，校验时必须先判断该 type，不能当作登录凭证使用。
 */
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

    /** 家长报告分享链接有效期：7 天。 */
    private static final long REPORT_SHARE_TTL = 7L * 24 * 60 * 60 * 1000;

    /**
     * 创建家长报告只读分享 Token，允许免登录查看指定学生、周期与科目的报告。
     */
    public String createReportShareToken(Long studentId, Long tenantId, String period, String week, String subject) {
        return createReportShareToken(studentId, tenantId, period, week, subject, 7);
    }

    /**
     * 同上，可指定有效天数（1–90 天），用于家长长期访问入口。
     */
    public String createReportShareToken(Long studentId, Long tenantId, String period, String week,
                                         String subject, int days) {
        int span = Math.max(1, Math.min(days, 90));
        Map<String, Object> claims = new HashMap<>();
        claims.put("type", "report-share");
        claims.put("studentId", studentId);
        if (tenantId != null) {
            claims.put("tenantId", tenantId);
        }
        claims.put("period", period == null ? "week" : period);
        if (week != null && !week.isBlank()) {
            claims.put("week", week);
        }
        if (subject != null && !subject.isBlank()) {
            claims.put("subject", subject);
        }
        return Jwts.builder()
                .setClaims(claims)
                .setSubject(String.valueOf(studentId))
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + span * 24L * 60 * 60 * 1000))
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