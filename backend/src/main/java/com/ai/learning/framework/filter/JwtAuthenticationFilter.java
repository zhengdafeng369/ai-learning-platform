package com.ai.learning.framework.filter;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.billing.BillingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ai.learning.modules.auth.service.AuthSessions;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * JWT认证过滤器 + 租户上下文设置
 *
 * @author system
 * @since 2026-06-15
 */
@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Set<String> PUBLIC_AUTH_PATHS = Set.of(
            "/api/auth/login", "/api/auth/tenant/list", "/api/auth/register",
            "/api/auth/registration-sms-required", "/api/auth/student-invite", "/api/auth/sms/code", "/api/auth/password-reset/sms"
    );

    @Autowired
    private JwtUtil jwtUtil;
    @Autowired private BillingService billing;
    @Autowired private ObjectMapper json;
    @Autowired private AuthSessions sessions;

    private static final Set<String> ACCOUNT_PATHS = Set.of(
            "/api/auth/logout", "/api/permissions/me", "/api/billing/me", "/api/billing/recharge/mine", "/api/billing/recharge/mine/wallet", "/api/billing/recharge/mine/invite-quote", "/api/billing/recharge/mine/bind-invite", "/api/user/info", "/api/user/profile", "/api/user/profile/avatar", "/api/user/changePassword", "/api/user/login-phone", "/api/user/login-phone/code", "/api/notices"
    );

    private static final Set<String> READ_ONLY_POSTS = Set.of("/api/user/page", "/api/role/page");

    @Override
    protected void doFilterInternal(@NotNull HttpServletRequest request,
                                    @NotNull HttpServletResponse response,
                                    @NotNull FilterChain chain) throws ServletException, IOException {

        String path = request.getRequestURI();
        String method = request.getMethod();

        // 公开接口直接放行
        if (PUBLIC_AUTH_PATHS.contains(path)
                || path.startsWith("/api/public/")
                || path.equals("/api/tenant/register") || path.equals("/api/tenant/register/status")
                || path.startsWith("/api/tenant/check-code")) {
            log.debug("[JWT认证] 公开接口放行，路径: {} {}", method, path);
            chain.doFilter(request, response);
            return;
        }

        log.debug("[JWT认证] 处理请求，路径: {} {}", method, path);

        // ========== 需要认证的接口 ==========
        String token = extractToken(request);

        if (token == null) {
            log.warn("[JWT认证] 请求未携带Token，路径: {} {}", method, path);
        } else if (!jwtUtil.validateToken(token)) {
            log.warn("[JWT认证] Token验证失败，路径: {} {}", method, path);
        } else {
            Long userId = jwtUtil.getUserId(token);
            if (!sessions.valid(token, userId)) {
                reject(response, 401, "登录会话已失效，请重新登录");
                return;
            }
            BillingService.Access entitlement = billing.access(userId, jwtUtil.getTenantId(token), jwtUtil.getRole(token));
            boolean support = (ACCOUNT_PATHS.contains(path) && (!"/api/notices".equals(path) || "GET".equals(method)))
                    || path.matches("/api/notices/[0-9]+/read")
                    || ("STUDENT".equals(jwtUtil.getRole(token)) && path.matches("/api/independent-teacher-invites/(teachers|preview|join)"));
            boolean readOnly = "GET".equals(method) || "HEAD".equals(method)
                    || ("POST".equals(method) && READ_ONLY_POSTS.contains(path));
            if (!entitlement.canViewHistory()) {
                reject(response, "账号已禁用或登录信息已变更".equals(entitlement.reason()) ? 401 : 403,
                        entitlement.reason());
                return;
            }
            if (!entitlement.allowed() && !readOnly && !support) {
                reject(response, 402, entitlement.reason() + "。仍可查看历史记录，续费后恢复此操作。");
                return;
            }
            String role = jwtUtil.getRole(token);
            String authority = switch (String.valueOf(role)) {
                case "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN" -> "INSTITUTION_ADMIN";
                case "SUPER_ADMIN", "TEACHER", "STUDENT" -> role;
                default -> null;
            };
            Long tenantId = jwtUtil.getTenantId(token);
            if (authority == null || ("INSTITUTION_ADMIN".equals(authority) && (tenantId == null || tenantId <= 0))) {
                reject(response, 403, "账号角色无效或缺少所属机构");
                return;
            }
            if (userId != null) {
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userId, null, List.of(new SimpleGrantedAuthority(authority)));
                SecurityContextHolder.getContext().setAuthentication(authentication);
                log.debug("[JWT认证] 设置认证信息：userId={}", userId);
            }

            // 2. 设置租户上下文
            if (tenantId != null) {
                TenantContext.setTenantId(tenantId);
                log.debug("[JWT认证] 设置租户上下文：tenantId={}", tenantId);
            }

            // 3. 设置角色
            if (role != null) {
                TenantContext.setTenantName(role);
                log.debug("[JWT认证] 设置角色：role={}", role);
            }

            log.info("[JWT认证] 认证成功，用户ID: {}, 租户ID: {}, 路径: {} {}",
                    userId, tenantId, method, path);
        }

        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
            log.debug("[JWT认证] 请求处理完成，清理上下文，路径: {} {}", method, path);
        }
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getWriter(), Map.of("code", status, "message", message));
    }

    /**
     * 从请求头提取Bearer Token
     */
    private String extractToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}