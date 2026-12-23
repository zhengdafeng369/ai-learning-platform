package com.ai.learning.framework.filter;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.permissions.StudentAccess;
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
 * <p>请求链路中的第二环（前有 RequestTraceFilter 生成 traceId）：解析 Bearer Token → 校验会话是否仍有效
 * → 调 {@code BillingService.access} 做权益判定 → 写入 SecurityContext 与 TenantContext → 放行到控制器，
 * 请求结束在 finally 中清理上下文。注意它不是 Spring Security 的完整鉴权链，只负责身份与权益，
 * 具体资源归属校验仍在各 Service 内完成。</p>
 *
 * <p>响应约定：会话失效或身份变更返回 401，角色无效/缺机构返回 403，
 * 权益到期（{@code allowed()==false}）且非只读、非账号类接口时返回 402；
 * 402 后历史数据仍可查询，续费即恢复写操作。公开路径与 {@code /api/public/**} 直接放行。</p>
 *
 * @author system
 * @since 2026-06-15
 */
@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Set<String> PUBLIC_AUTH_PATHS = Set.of(
            "/api/auth/login", "/api/auth/tenant/list", "/api/auth/register",
            "/api/auth/registration-sms-required", "/api/auth/student-registration-enabled", "/api/auth/student-invite", "/api/auth/sms/code", "/api/auth/password-reset/sms"
    );

    @Autowired
    private JwtUtil jwtUtil;
    @Autowired private BillingService billing;
    @Autowired private ObjectMapper json;
    @Autowired private AuthSessions sessions;
    @Autowired private StudentAccess studentAccess;

    /** 学生端关闭时仍放行的路径：登出、活跃续期与权限查询，保证前端能清理会话并识别关闭状态。 */
    private static final Set<String> STUDENT_DISABLED_PATHS = Set.of(
            "/api/auth/logout", "/api/auth/touch", "/api/permissions/me");

    private static final Set<String> ACCOUNT_PATHS = Set.of(
            "/api/auth/logout", "/api/auth/touch", "/api/permissions/me", "/api/billing/me", "/api/billing/recharge/mine", "/api/billing/recharge/mine/wallet", "/api/billing/recharge/mine/invite-quote", "/api/billing/recharge/mine/bind-invite", "/api/user/info", "/api/user/profile", "/api/user/profile/avatar", "/api/user/changePassword", "/api/user/login-phone", "/api/user/login-phone/code", "/api/notices"
    );

    private static final Set<String> READ_ONLY_POSTS = Set.of("/api/user/page", "/api/role/page");

    /**
     * 认证与权益判定的主流程。
     * <p>
     * 无 Token 或 Token 非法时不直接拒绝，而是按匿名请求继续走过滤器链，由下游按路径决定是否拦截；
     * 只有会话失效、身份变更、角色无效、权益到期这几种确定性问题才会提前写出 JSON 响应并中断链路。
     * 只读请求（GET/HEAD 及少量分页查询 POST）与账号类接口不受权益限制，保证到期用户仍能查看历史与完成缴费。
     */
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
                // 登出必须幂等：token 合法但服务端会话已过期/已被清理时也放行，
                // 由控制器照常清理并返回成功，前端才能正常退出而不是收到 401。
                if ("/api/auth/logout".equals(path)) {
                    chain.doFilter(request, response);
                    return;
                }
                reject(response, 401, "登录会话已失效，请重新登录");
                return;
            }
            String role = jwtUtil.getRole(token);
            // 学生端三级开关（A > B > C）任一未开启，已登录学生的业务请求立即被拒，仅保留退出与权限查询路径
            if ("STUDENT".equals(role) && !studentAccess.allowed(userId, role, jwtUtil.getTenantId(token))
                    && !STUDENT_DISABLED_PATHS.contains(path)) {
                reject(response, 403, "学生端暂未开放使用");
                return;
            }
            BillingService.Access entitlement = billing.access(userId, jwtUtil.getTenantId(token), role);
            boolean support = (ACCOUNT_PATHS.contains(path) && (!"/api/notices".equals(path) || "GET".equals(method)))
                    || path.matches("/api/notices/[0-9]+/read")
                    || ("STUDENT".equals(role) && path.matches("/api/independent-teacher-invites/(teachers|preview|join)"));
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