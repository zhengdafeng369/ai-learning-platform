package com.ai.learning.modules.permissions;

import com.ai.learning.framework.common.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;

/**
 * 把功能权限校验挂到所有 /api/** 请求上：请求进入 Controller 前按「角色 + 接口路径 + 方法类型」判定。
 *
 * <p>判定放在拦截器而不是注解上，是为了让新增接口只要落在某个功能点的路径模式内就自动受控，
 * 漏配的路径按放行处理。拒绝时直接写 403 与统一提示文案（生成同类题单独提示需购买/授权），
 * 不走全局异常处理器，避免被当成 500。OPTIONS 预检与未匹配到映射的请求直接放行。
 */
@Configuration
@RequiredArgsConstructor
public class FeaturePermissionWebConfig implements WebMvcConfigurer {
    private final FeaturePermissions permissions;
    private final ObjectMapper json;

    /**
     * 给所有 {@code /api/**} 请求挂上功能权限拦截器。
     * <p>
     * 无副作用的配置动作：未匹配到映射或 OPTIONS 预检直接放行；判定拒绝时直接写 403 与统一文案
     * （生成同类题的路径单独提示需授权/购买），不走全局异常处理器。
     *
     * @param registry 拦截器注册表
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
                Object mapping = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                if (mapping == null || "OPTIONS".equals(request.getMethod())
                        || permissions.allows(TenantContext.getTenantName(), mapping.toString(), request.getMethod())) return true;
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json;charset=UTF-8");
                String message = mapping.toString().startsWith("/api/practice/similar/")
                        ? "生成同类题需要超级管理员授权或有效的已购学生权益"
                        : "当前角色未获授权使用此功能，请联系平台管理员";
                json.writeValue(response.getWriter(), Map.of("code", 403, "message", message));
                return false;
            }
        }).addPathPatterns("/api/**");
    }
}
