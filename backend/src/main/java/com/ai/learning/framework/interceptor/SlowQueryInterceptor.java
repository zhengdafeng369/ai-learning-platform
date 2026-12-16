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
    /**
     * 拦截 MyBatis 查询与更新，按耗时分级输出。
     * <p>
     * 超过 {@link #SLOW_QUERY_THRESHOLD}（2000ms）输出 WARN，否则输出 DEBUG；
     * 日志只带 Mapper 全名、耗时和影响/返回行数，不含 SQL 与参数，避免泄露个人资料。
     *
     * @param invocation MyBatis 调用封装
     * @return 原始执行结果
     * @throws Throwable 原样抛出执行失败
     */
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

    /**
     * 用 MyBatis 插件包装目标 Executor。
     *
     * @param target 被包装的代理对象
     * @return 包装后的对象
     */
    @Override
    public Object plugin(Object target) {
        return Plugin.wrap(target, this);
    }

    /**
     * 读取插件属性 {@code slowQueryThreshold}。
     * <p>
     * 注意：当前阈值是常量，配置项只做格式校验与告警，不会真正生效；
     * 需要动态阈值时必须先去掉常量 final 限制，避免误以为改配置即可调整。
     *
     * @param properties 插件配置
     */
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