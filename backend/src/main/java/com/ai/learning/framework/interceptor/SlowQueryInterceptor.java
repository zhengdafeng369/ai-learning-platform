package com.ai.learning.framework.interceptor;

import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.stereotype.Component;

import java.util.Properties;

/**
 * MyBatis慢查询拦截器
 * 监控SQL执行时间，记录超过阈值的慢查询
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
@Component
@Intercepts({
        @Signature(
                type = Executor.class,
                method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}
        ),
        @Signature(
                type = Executor.class,
                method = "update",
                args = {MappedStatement.class, Object.class}
        )
})
public class SlowQueryInterceptor implements Interceptor {

    /**
     * 慢查询阈值（毫秒）
     * 默认值：2000ms
     */
    private static final long SLOW_QUERY_THRESHOLD = 2000;

    // 作用：记录 Mapper 操作、耗时和返回数量。
    // 目的：关联请求与查询诊断，避免输出 SQL、参数和个人资料。
    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        MappedStatement mappedStatement = (MappedStatement) invocation.getArgs()[0];
        String sqlId = mappedStatement.getId();
        long startTime = System.nanoTime();
        try {
            Object result = invocation.proceed();
            long duration = (System.nanoTime() - startTime) / 1_000_000;
            Object rows = result instanceof java.util.Collection<?> collection ? collection.size()
                    : result instanceof Number ? result : "unknown";
            if (duration > SLOW_QUERY_THRESHOLD) {
                log.warn("数据库慢操作 mapper={} duration_ms={} rows={}", sqlId, duration, rows);
            } else {
                log.debug("数据库执行完成 mapper={} duration_ms={} rows={}", sqlId, duration, rows);
            }
            return result;
        } catch (Throwable failure) {
            log.warn("数据库执行失败 mapper={} duration_ms={} type={}", sqlId,
                    (System.nanoTime() - startTime) / 1_000_000, failure.getClass().getSimpleName());
            throw failure;
        }
    }

    @Override
    public Object plugin(Object target) {
        return Plugin.wrap(target, this);
    }

    @Override
    public void setProperties(Properties properties) {
        // 可以从配置文件读取自定义配置
        String threshold = properties.getProperty("slowQueryThreshold");
        if (threshold != null && !threshold.isEmpty()) {
            try {
                // 这里可以设置自定义的慢查询阈值
                // SLOW_QUERY_THRESHOLD = Long.parseLong(threshold);
            } catch (NumberFormatException e) {
                log.warn("慢查询阈值配置无效：{}，使用默认值：{}ms", threshold, SLOW_QUERY_THRESHOLD);
            }
        }
    }
}