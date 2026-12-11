package com.ai.learning.framework.aspect;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;

@Slf4j
@Aspect
@Component
public class JdbcAuditAspect {
    // 作用：记录 Spring 管理的 JDBC 操作、SQL 摘要、耗时和结果形态。
    // 目的：用同一请求的 traceId 排查 SQL，避免记录绑定参数及结果内容。
    @Around("execution(public * org.springframework.jdbc.core.JdbcTemplate.*(..))"
            + " && (execution(* query*(..)) || execution(* update(..))"
            + " || execution(* batchUpdate(..)) || execution(* execute(..)) || execution(* call(..)))")
    public Object traceJdbc(ProceedingJoinPoint invocation) throws Throwable {
        var args = invocation.getArgs();
        String statement = args.length > 0 && args[0] instanceof String sql
                ? HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sql.getBytes(StandardCharsets.UTF_8)), 0, 8)
                : "-";
        String operation = invocation.getSignature().getName();
        long start = System.nanoTime();
        try {
            Object result = invocation.proceed();
            Object count = result instanceof Collection<?> rows ? rows.size()
                    : result instanceof Map<?, ?> fields ? fields.size()
                    : result instanceof int[] batches ? batches.length
                    : "update".equals(operation) && result instanceof Integer affected ? affected : "-";
            log.debug("JDBC 执行完成 operation={} statement={} duration_ms={} result_type={} result_size={}",
                    operation, statement, elapsed(start), result == null ? "null" : result.getClass().getSimpleName(), count);
            return result;
        } catch (Throwable failure) {
            log.warn("JDBC 执行失败 operation={} statement={} duration_ms={} type={}",
                    operation, statement, elapsed(start), failure.getClass().getSimpleName());
            throw failure;
        }
    }

    private long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
