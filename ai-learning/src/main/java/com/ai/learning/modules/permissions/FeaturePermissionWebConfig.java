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

@Configuration
@RequiredArgsConstructor
public class FeaturePermissionWebConfig implements WebMvcConfigurer {
    private final FeaturePermissions permissions;
    private final ObjectMapper json;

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
