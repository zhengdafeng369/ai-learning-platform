package com.ai.learning.framework.log;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * 日志上下文管理工具类
 * 用于管理请求追踪信息，包括traceId、userId、tenantId等
 * 使用MDC（Mapped Diagnostic Context）在日志中传递上下文信息
 *
 * @author system
 * @since 2024-07-02
 */
public class TraceContext {

    /**
     * 请求追踪ID
     */
    private static final String TRACE_ID = "traceId";

    /**
     * 用户ID
     */
    private static final String USER_ID = "userId";

    /**
     * 用户名
     */
    private static final String USERNAME = "username";

    /**
     * 租户ID
     */
    private static final String TENANT_ID = "tenantId";

    /**
     * 租户名称
     */
    private static final String TENANT_NAME = "tenantName";

    /**
     * 请求路径
     */
    private static final String REQUEST_URI = "requestUri";

    /**
     * 请求方法
     */
    private static final String REQUEST_METHOD = "requestMethod";

    /**
     * 客户端IP
     */
    private static final String CLIENT_IP = "clientIp";

    /**
     * 生成唯一的traceId
     * 使用UUID，去除横杠，取前16位保证唯一性和可读性
     *
     * @return traceId
     */
    public static String generateTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * 设置traceId到MDC
     *
     * @param traceId 请求追踪ID
     */
    public static void setTraceId(String traceId) {
        if (traceId != null && !traceId.isEmpty()) {
            MDC.put(TRACE_ID, traceId);
        }
    }

    /**
     * 生成并设置traceId
     *
     * @return 生成的traceId
     */
    public static String generateAndSetTraceId() {
        String traceId = generateTraceId();
        setTraceId(traceId);
        return traceId;
    }

    /**
     * 获取当前traceId
     *
     * @return traceId，如果不存在则返回空字符串
     */
    public static String getTraceId() {
        return MDC.get(TRACE_ID);
    }

    /**
     * 设置用户ID
     *
     * @param userId 用户ID
     */
    public static void setUserId(Long userId) {
        if (userId != null) {
            MDC.put(USER_ID, String.valueOf(userId));
        }
    }

    /**
     * 获取当前用户ID
     *
     * @return 用户ID字符串
     */
    public static String getUserId() {
        return MDC.get(USER_ID);
    }

    /**
     * 设置用户名
     *
     * @param username 用户名
     */
    public static void setUsername(String username) {
        if (username != null && !username.isEmpty()) {
            MDC.put(USERNAME, username);
        }
    }

    /**
     * 获取当前用户名
     *
     * @return 用户名
     */
    public static String getUsername() {
        return MDC.get(USERNAME);
    }

    /**
     * 设置租户ID
     *
     * @param tenantId 租户ID
     */
    public static void setTenantId(Long tenantId) {
        if (tenantId != null) {
            MDC.put(TENANT_ID, String.valueOf(tenantId));
        }
    }

    /**
     * 获取当前租户ID
     *
     * @return 租户ID字符串
     */
    public static String getTenantId() {
        return MDC.get(TENANT_ID);
    }

    /**
     * 设置租户名称
     *
     * @param tenantName 租户名称
     */
    public static void setTenantName(String tenantName) {
        if (tenantName != null && !tenantName.isEmpty()) {
            MDC.put(TENANT_NAME, tenantName);
        }
    }

    /**
     * 获取当前租户名称
     *
     * @return 租户名称
     */
    public static String getTenantName() {
        return MDC.get(TENANT_NAME);
    }

    /**
     * 设置请求路径
     *
     * @param requestUri 请求路径
     */
    public static void setRequestUri(String requestUri) {
        if (requestUri != null && !requestUri.isEmpty()) {
            MDC.put(REQUEST_URI, requestUri);
        }
    }

    /**
     * 获取当前请求路径
     *
     * @return 请求路径
     */
    public static String getRequestUri() {
        return MDC.get(REQUEST_URI);
    }

    /**
     * 设置请求方法
     *
     * @param requestMethod 请求方法
     */
    public static void setRequestMethod(String requestMethod) {
        if (requestMethod != null && !requestMethod.isEmpty()) {
            MDC.put(REQUEST_METHOD, requestMethod);
        }
    }

    /**
     * 获取当前请求方法
     *
     * @return 请求方法
     */
    public static String getRequestMethod() {
        return MDC.get(REQUEST_METHOD);
    }

    /**
     * 设置客户端IP
     *
     * @param clientIp 客户端IP
     */
    public static void setClientIp(String clientIp) {
        if (clientIp != null && !clientIp.isEmpty()) {
            MDC.put(CLIENT_IP, clientIp);
        }
    }

    /**
     * 获取当前客户端IP
     *
     * @return 客户端IP
     */
    public static String getClientIp() {
        return MDC.get(CLIENT_IP);
    }

    /**
     * 清除所有MDC上下文信息
     * 通常在请求结束时调用，避免线程池复用时的上下文污染
     */
    public static void clear() {
        MDC.clear();
    }

    /**
     * 获取完整的日志上下文信息
     * 用于调试和日志分析
     *
     * @return 上下文信息字符串
     */
    public static String getContextInfo() {
        return String.format("[traceId=%s, userId=%s, username=%s, tenantId=%s, uri=%s, method=%s]",
                getTraceId(), getUserId(), getUsername(), getTenantId(),
                getRequestUri(), getRequestMethod());
    }

    /**
     * 获取用户相关上下文信息
     * 用于业务日志中记录用户信息
     *
     * @return 用户上下文信息字符串
     */
    public static String getUserContext() {
        return String.format("[userId=%s, username=%s, tenantId=%s]",
                getUserId(), getUsername(), getTenantId());
    }

    /**
     * 获取请求相关上下文信息
     * 用于请求日志中记录请求信息
     *
     * @return 请求上下文信息字符串
     */
    public static String getRequestContext() {
        return String.format("[traceId=%s, uri=%s, method=%s, clientIp=%s]",
                getTraceId(), getRequestUri(), getRequestMethod(), getClientIp());
    }
}