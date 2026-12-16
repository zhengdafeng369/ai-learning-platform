package com.ai.learning.framework.filter;

import com.ai.learning.framework.log.TraceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 请求追踪过滤器
 * 为每个请求生成唯一的traceId，并在MDC中设置请求上下文信息
 * 确保日志能够关联到同一个请求，便于问题排查和日志分析
 *
 * <p>执行顺序为最高优先级，是整条请求链路的第一环。响应头会回传 {@code X-Trace-Id}，
 * 前端报障时提供该编号即可直接检索日志。上游传入的 traceId 只在匹配
 * {@code [A-Za-z0-9_-]{8,64}} 时透传，否则重新生成，避免日志与响应头被任意内容污染。
 * 请求耗时超过 3000ms 会额外打一条 WARN 慢请求日志；静态资源与健康检查不参与追踪。</p>
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTraceFilter extends OncePerRequestFilter {

    private static final String TRACE_ID_HEADER = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                     HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {
        // 请求开始时间
        long startTime = System.nanoTime();

        try {
            // 1. 生成或获取traceId
            String traceId = getOrGenerateTraceId(request);

            // 2. 设置MDC上下文
            TraceContext.setTraceId(traceId);
            TraceContext.setRequestUri(request.getRequestURI());
            TraceContext.setRequestMethod(request.getMethod());
            TraceContext.setClientIp(getClientIp(request));

            // 3. 设置响应头，返回traceId给客户端
            response.setHeader(TRACE_ID_HEADER, traceId);

            // 4. 记录请求开始日志
            log.info("[请求开始] {} {} - traceId={}, clientIp={}, userAgent={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    traceId,
                    TraceContext.getClientIp(),
                    request.getHeader("User-Agent"));

            // 5. 执行过滤器链
            filterChain.doFilter(request, response);

            // 6. 记录请求完成日志
            long duration = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime);
            int status = response.getStatus();
            log.info("[请求完成] {} {} - traceId={}, status={}, duration={}ms",
                    request.getMethod(),
                    request.getRequestURI(),
                    traceId,
                    status,
                    duration);

            // 7. 记录慢请求（超过3秒）
            if (duration > 3000) {
                log.warn("[慢请求] {} {} - traceId={}, duration={}ms, 超过阈值3000ms",
                        request.getMethod(),
                        request.getRequestURI(),
                        traceId,
                        duration);
            }

        } catch (Exception e) {
            // 记录请求异常
            long duration = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime);
            log.error("[请求异常] {} {} - traceId={}, duration={}ms, error={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    TraceContext.getTraceId(),
                    duration,
                    e.getMessage(),
                    e);
            throw e;
        } finally {
            // 8. 清除MDC上下文，避免线程池复用时的上下文污染
            TraceContext.clear();
        }
    }

    /**
     * 获取或生成traceId
     * 仅透传符合格式的请求编号，防止日志与响应头被任意内容污染。
     *
     * @param request HTTP请求
     * @return traceId
     */
    private String getOrGenerateTraceId(HttpServletRequest request) {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        if (traceId == null || !traceId.matches("[A-Za-z0-9_-]{8,64}")) {
            traceId = TraceContext.generateTraceId();
        }
        return traceId;
    }

    private String getClientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 不需要追踪的路径（静态资源、健康检查等）
        String path = request.getRequestURI();
        return path.startsWith("/actuator") ||
               path.startsWith("/static") ||
               path.startsWith("/favicon.ico") ||
               path.endsWith(".html") ||
               path.endsWith(".css") ||
               path.endsWith(".js") ||
               path.endsWith(".png") ||
               path.endsWith(".jpg") ||
               path.endsWith(".jpeg") ||
               path.endsWith(".gif") ||
               path.endsWith(".ico");
    }
}