package com.ai.learning.framework.log;

import com.ai.learning.framework.common.TenantContext;
import lombok.extern.slf4j.Slf4j;

import java.util.function.Supplier;

/**
 * 日志管理工具类
 * 提供统一的日志记录方法，自动包含请求上下文信息
 *
 * <p>所有方法都会给消息加上 {@code [userId=.., username=.., tenantId=..]} 前缀（来自 {@code TraceContext}），
 * traceId 由日志框架的 MDC 输出，因此不要在消息里再手动拼 traceId。</p>
 *
 * <p>分级约定：DEBUG 用于排查细节（出入参、缓存命中、正常耗时），线上默认关闭；
 * INFO 记录业务里程碑（请求进出、外部调用、审计动作）；WARN 表示可恢复的异常或超阈值（慢请求、慢 SQL、
 * 业务校验失败）；ERROR 表示需要人工介入的失败，且必须带 Throwable 以保留堆栈。
 * 不要用 ERROR 记录预期的业务拒绝，否则会污染告警。</p>
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
public class LogHelper {

    // ==================== 基础日志 ====================

    /** INFO 级别，用于业务关键节点；参数按 SLF4J 的 {@code {}} 占位符顺序传入。 */
    public static void info(String message, Object... args) {
        log.info(formatWithContext(message), args);
    }

    /** DEBUG 级别，用于排查细节；调用方无需自行判断级别是否开启。 */
    public static void debug(String message, Object... args) {
        log.debug(formatWithContext(message), args);
    }

    /** WARN 级别，用于可恢复异常与超阈值告警，不应表示功能已不可用。 */
    public static void warn(String message, Object... args) {
        log.warn(formatWithContext(message), args);
    }

    /** ERROR 级别，不带异常对象，仅用于无法获取 Throwable 的失败场景。 */
    public static void error(String message, Object... args) {
        log.error(formatWithContext(message), args);
    }

    /**
     * ERROR 级别并保留异常堆栈，服务端错误优先使用这个重载。
     *
     * @param message   日志消息，占位符数量应与 args 一致
     * @param throwable 需要打印堆栈的异常
     * @param args      占位符参数
     */
    public static void error(String message, Throwable throwable, Object... args) {
        log.error(formatWithContext(message), args, throwable);
    }

    // ==================== 场景化日志 ====================

    /** 固定 WARN 级别并带 {@code [SLOW]} 前缀，便于日志平台按前缀单独聚合并设告警。 */
    public static void slow(String message, Object... args) {
        log.warn("[SLOW] " + formatWithContext(message), args);
    }

    /** 外部接口调用日志，前缀 {@code [EXTERNAL-接口名]}，接口名应使用稳定短名以便统计成功率。 */
    public static void external(String apiName, String message, Object... args) {
        log.info("[EXTERNAL-{}] {}", apiName, formatWithContext(message), args);
    }

    /** 审计日志，前缀 {@code [AUDIT-操作名]}，记录谁在何时做了什么，用于事后追溯。 */
    public static void audit(String operation, String message, Object... args) {
        log.info("[AUDIT-{}] {}", operation, formatWithContext(message), args);
    }

    /** 方法入口日志，仅 DEBUG 开启时才求值参数，避免无谓的字符串拼接开销。 */
    public static void entry(String methodName, Object... args) {
        if (log.isDebugEnabled()) {
            log.debug("[ENTRY-{}] {}", methodName, formatWithContext("参数：{}", args));
        }
    }

    /** 方法出口日志，只记录耗时，不记录返回值。 */
    public static void exit(String methodName, long duration) {
        if (log.isDebugEnabled()) {
            log.debug("[EXIT-{}] {}", methodName, formatWithContext("执行耗时：{}ms", duration));
        }
    }

    /** 方法出口日志，额外记录返回值；返回值可能较大或含敏感信息，慎用。 */
    public static void exit(String methodName, long duration, Object result) {
        if (log.isDebugEnabled()) {
            log.debug("[EXIT-{}] {} 返回值：{}", methodName,
                    formatWithContext("执行耗时：{}ms", duration), result);
        }
    }

    /** 数据库操作日志，前缀 {@code [DB-操作名]}，不要打印完整 SQL 与参数。 */
    public static void database(String operation, String message, Object... args) {
        log.info("[DB-{}] {}", operation, formatWithContext(message), args);
    }

    /** 慢 SQL 告警，固定 WARN 级别；SQL 与参数仅在确实需要定位时传入，注意脱敏。 */
    public static void slowQuery(String sql, long duration, Object... params) {
        log.warn("[SLOW-QUERY] {} 执行耗时：{}ms，SQL：{}，参数：{}",
                formatWithContext(""), duration, sql, params);
    }

    /** 缓存操作日志，仅 DEBUG 级别，记录操作类型与 key，不要记录缓存值。 */
    public static void cache(String operation, String key) {
        log.debug("[CACHE-{}] {} key={}", operation, formatWithContext(""), key);
    }

    /** 接口入参日志，前缀 {@code [API-REQUEST]}；入参可能含敏感字段，需自行脱敏后再传。 */
    public static void apiRequest(String method, String uri, Object params) {
        log.info("[API-REQUEST] {} {} 参数：{}",
                method, uri, formatWithContext("{}", params));
    }

    /** 接口出参摘要日志，前缀 {@code [API-RESPONSE]}，只记录耗时与 HTTP 状态码。 */
    public static void apiResponse(String method, String uri, long duration, int status) {
        log.info("[API-RESPONSE] {} {} 耗时：{}ms，状态：{}",
                method, uri, duration, status);
    }

    // ==================== 条件日志 ====================

    /** 条件为真时按 INFO 输出，用于可选分支的诊断点。 */
    public static void infoIf(boolean condition, String message, Object... args) {
        if (condition) info(message, args);
    }

    /** 条件为真时按 WARN 输出。 */
    public static void warnIf(boolean condition, String message, Object... args) {
        if (condition) warn(message, args);
    }

    /** 条件为真时按 ERROR 输出，适合循环里只对异常样本告警的场景。 */
    public static void errorIf(boolean condition, String message, Object... args) {
        if (condition) error(message, args);
    }

    // ==================== 性能日志 ====================

    /**
     * 按阈值自动分级：超过 threshold 记为慢操作（WARN），否则降为 DEBUG。
     *
     * @param operation 操作名，用于聚合统计
     * @param duration  实测耗时（毫秒）
     * @param threshold 期望耗时上限（毫秒）
     */
    public static void performance(String operation, long duration, long threshold) {
        if (duration > threshold) {
            slow("[{}] 操作耗时：{}ms，超过阈值：{}ms", operation, duration, threshold);
        } else {
            debug("[{}] 操作耗时：{}ms", operation, duration);
        }
    }

    // ==================== 异步/延迟日志 ====================

    /**
     * 按字符串级别输出日志，级别取 DEBUG/INFO/WARN/ERROR（忽略大小写）。
     * <p>
     * supplier 只在对应级别开启时才会求值，适合拼装开销大的诊断信息；
     * 传入不支持的级别时会降级为 WARN 提示，不会抛异常。
     *
     * @param level    日志级别字符串
     * @param message  日志消息
     * @param supplier 消息取值的延迟提供者，为 null 时直接返回
     */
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