package com.ai.learning.framework.log;

import com.ai.learning.framework.common.TenantContext;
import lombok.extern.slf4j.Slf4j;

import java.util.function.Supplier;

/**
 * 日志管理工具类
 * 提供统一的日志记录方法，自动包含请求上下文信息
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
public class LogHelper {

    // ==================== 基础日志 ====================

    public static void info(String message, Object... args) {
        log.info(formatWithContext(message), args);
    }

    public static void debug(String message, Object... args) {
        log.debug(formatWithContext(message), args);
    }

    public static void warn(String message, Object... args) {
        log.warn(formatWithContext(message), args);
    }

    public static void error(String message, Object... args) {
        log.error(formatWithContext(message), args);
    }

    public static void error(String message, Throwable throwable, Object... args) {
        log.error(formatWithContext(message), args, throwable);
    }

    // ==================== 场景化日志 ====================

    public static void slow(String message, Object... args) {
        log.warn("[SLOW] " + formatWithContext(message), args);
    }

    public static void external(String apiName, String message, Object... args) {
        log.info("[EXTERNAL-{}] {}", apiName, formatWithContext(message), args);
    }

    public static void audit(String operation, String message, Object... args) {
        log.info("[AUDIT-{}] {}", operation, formatWithContext(message), args);
    }

    public static void entry(String methodName, Object... args) {
        if (log.isDebugEnabled()) {
            log.debug("[ENTRY-{}] {}", methodName, formatWithContext("参数：{}", args));
        }
    }

    public static void exit(String methodName, long duration) {
        if (log.isDebugEnabled()) {
            log.debug("[EXIT-{}] {}", methodName, formatWithContext("执行耗时：{}ms", duration));
        }
    }

    public static void exit(String methodName, long duration, Object result) {
        if (log.isDebugEnabled()) {
            log.debug("[EXIT-{}] {} 返回值：{}", methodName,
                    formatWithContext("执行耗时：{}ms", duration), result);
        }
    }

    public static void database(String operation, String message, Object... args) {
        log.info("[DB-{}] {}", operation, formatWithContext(message), args);
    }

    public static void slowQuery(String sql, long duration, Object... params) {
        log.warn("[SLOW-QUERY] {} 执行耗时：{}ms，SQL：{}，参数：{}",
                formatWithContext(""), duration, sql, params);
    }

    public static void cache(String operation, String key) {
        log.debug("[CACHE-{}] {} key={}", operation, formatWithContext(""), key);
    }

    public static void apiRequest(String method, String uri, Object params) {
        log.info("[API-REQUEST] {} {} 参数：{}",
                method, uri, formatWithContext("{}", params));
    }

    public static void apiResponse(String method, String uri, long duration, int status) {
        log.info("[API-RESPONSE] {} {} 耗时：{}ms，状态：{}",
                method, uri, duration, status);
    }

    // ==================== 条件日志 ====================

    public static void infoIf(boolean condition, String message, Object... args) {
        if (condition) info(message, args);
    }

    public static void warnIf(boolean condition, String message, Object... args) {
        if (condition) warn(message, args);
    }

    public static void errorIf(boolean condition, String message, Object... args) {
        if (condition) error(message, args);
    }

    // ==================== 性能日志 ====================

    public static void performance(String operation, long duration, long threshold) {
        if (duration > threshold) {
            slow("[{}] 操作耗时：{}ms，超过阈值：{}ms", operation, duration, threshold);
        } else {
            debug("[{}] 操作耗时：{}ms", operation, duration);
        }
    }

    // ==================== 异步/延迟日志 ====================

    public static void asyncLog(String level, String message, Supplier<Object> supplier) {
        if (supplier == null) return;
        Object value = supplier.get();
        switch (level.toUpperCase()) {
            case "DEBUG":
                if (log.isDebugEnabled()) log.debug(formatWithContext(message), value);
                break;
            case "INFO":
                if (log.isInfoEnabled()) log.info(formatWithContext(message), value);
                break;
            case "WARN":
                if (log.isWarnEnabled()) log.warn(formatWithContext(message), value);
                break;
            case "ERROR":
                if (log.isErrorEnabled()) log.error(formatWithContext(message), value);
                break;
            default:
                log.warn("不支持的日志级别：{}", level);
        }
    }

    // ==================== 核心工具方法 ====================

    /**
     * 为消息追加上下文信息（前缀）
     */
    private static String formatWithContext(String message) {
        String context = TenantContext.getUserContext(); // 假设返回类似 "[userId:123] "
        return context == null || context.isEmpty() ? message : context + " " + message;
    }

    /**
     * 重载：支持占位符格式化，然后将上下文追加上去
     * 注意：此方法会直接用参数替换占位符，返回完整字符串
     */
    private static String formatWithContext(String message, Object... args) {
        String formatted = message;
        if (args != null && args.length > 0) {
            // 使用 Slf4j 的 MessageFormatter 或简单的 String.format
            // 注意：此处使用 SLF4J 的 MessageFormatter 可保持 {} 占位符风格
            formatted = org.slf4j.helpers.MessageFormatter.arrayFormat(message, args).getMessage();
        }
        return formatWithContext(formatted);
    }
}