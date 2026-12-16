package com.ai.learning.framework.config;

/**
 * Sa-Token 配置的占位类，当前为空实现。
 * <p>
 * 项目的认证与鉴权实际由 {@code JwtAuthenticationFilter} 加 Spring Security 规则完成，
 * 并未启用 Sa-Token；不要把权限逻辑搬到这里，否则会与 JWT 过滤器形成两套并行的判定。
 */
public class SaTokenConfig {
}
