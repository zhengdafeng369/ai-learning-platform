package com.ai.learning.framework.aspect;

import com.ai.learning.framework.log.LogHelper;
import com.ai.learning.framework.log.TraceContext;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 性能监控切面
 * 自动监控带@Monitor注解的方法的执行时间
 *
 * 使用示例：
 * <pre>
 * @Monitor(threshold = 1000, description = "用户数据查询")
 * public User getUserById(Long id) {
 *     // 业务逻辑
 * }
 * </pre>
 *
 * @author system
 * @since 2024-07-02
 */
@Slf4j
@Aspect
@Component
public class PerformanceMonitorAspect {

    /**
     * 定义切点：所有带@Monitor注解的方法
     */
    @Pointcut("@annotation(com.ai.learning.framework.annotation.Monitor)")
    public void monitorPointcut() {
    }

    /**
     * 环绕通知：监控方法执行时间
     */
    @Around("monitorPointcut() && @annotation(monitor)")
    public Object around(ProceedingJoinPoint joinPoint, com.ai.learning.framework.annotation.Monitor monitor) throws Throwable {
        String className = joinPoint.getTarget().getClass().getSimpleName();
        String methodName = joinPoint.getSignature().getName();
        String fullMethodName = className + "." + methodName;

        // 获取监控配置
        long threshold = monitor.threshold();
        String description = monitor.description();
        boolean logParams = monitor.logParams();
        boolean logResult = monitor.logResult();

        long startTime = System.currentTimeMillis();

        try {
            // 记录方法入口
            if (log.isDebugEnabled()) {
                String params = logParams ? Arrays.toString(joinPoint.getArgs()) : "[参数省略]";
                log.debug("[性能监控] 开始执行方法：{}, 描述：{}, 参数：{}",
                        fullMethodName, description, params);
            }

            // 执行方法
            Object result = joinPoint.proceed();

            // 计算执行时间
            long duration = System.currentTimeMillis() - startTime;

            // 记录方法出口
            if (log.isDebugEnabled()) {
                String resultStr = logResult ? String.valueOf(result) : "[返回值省略]";
                log.debug("[性能监控] 方法执行完成：{}, 耗时：{}ms, 返回值：{}",
                        fullMethodName, duration, resultStr);
            }

            // 检查是否超过阈值
            if (duration > threshold) {
                LogHelper.slow("[性能监控] 方法执行超时：{}, 描述：{}, 耗时：{}ms, 阈值：{}ms",
                        fullMethodName, description, duration, threshold);

                // 记录详细信息
                if (logParams) {
                    log.warn("[性能监控] 超时方法参数：{}", Arrays.toString(joinPoint.getArgs()));
                }
            } else {
                // 记录正常性能数据
                LogHelper.debug("[性能监控] 方法执行：{}, 耗时：{}ms", fullMethodName, duration);
            }

            return result;

        } catch (Exception e) {
            // 记录异常情况
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[性能监控] 方法执行异常：{}, 描述：{}, 耗时：{}ms, 异常：{}",
                    fullMethodName, description, duration, e.getMessage(), e);
            throw e;
        }
    }

    /**
     * 定义切点：所有Service层的方法（自动监控，但不强制要求@Monitor注解）
     */
    @Pointcut("execution(* com.ai.learning.modules..service..*.*(..))")
    public void serviceLayerPointcut() {
    }

    /**
     * 环绕通知：自动监控Service层方法的执行时间（仅记录慢方法）
     */
    @Around("serviceLayerPointcut()")
    public Object monitorServiceLayer(ProceedingJoinPoint joinPoint) throws Throwable {
        String className = joinPoint.getTarget().getClass().getSimpleName();
        String methodName = joinPoint.getSignature().getName();

        // 只监控公共方法
        if (!java.lang.reflect.Modifier.isPublic(joinPoint.getSignature().getModifiers())) {
            return joinPoint.proceed();
        }

        long startTime = System.currentTimeMillis();
        long slowThreshold = 2000; // Service层慢操作阈值：2秒

        try {
            Object result = joinPoint.proceed();
            long duration = System.currentTimeMillis() - startTime;

            // 只记录超过阈值的慢方法
            if (duration > slowThreshold) {
                LogHelper.slow("[性能监控] Service层慢方法：{}.{}, 耗时：{}ms, 阈值：{}ms",
                        className, methodName, duration, slowThreshold);
            }

            return result;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[性能监控] Service层方法异常：{}.{}, 耗时：{}ms",
                    className, methodName, duration);
            throw e;
        }
    }

    /**
     * 定义切点：所有Controller层的方法
     */
    @Pointcut("execution(* com.ai.learning.modules..controller..*.*(..))")
    public void controllerLayerPointcut() {
    }

    /**
     * 环绕通知：自动监控Controller层方法的执行时间
     */
    @Around("controllerLayerPointcut()")
    public Object monitorControllerLayer(ProceedingJoinPoint joinPoint) throws Throwable {
        String className = joinPoint.getTarget().getClass().getSimpleName();
        String methodName = joinPoint.getSignature().getName();

        long startTime = System.currentTimeMillis();
        long slowThreshold = 1000; // Controller层慢操作阈值：1秒

        try {
            Object result = joinPoint.proceed();
            // 作用：记录返回对象类型与业务码。
            // 目的：定位 HTTP 请求成功但业务失败的场景，省略响应正文。
            if (result instanceof com.ai.learning.framework.response.Result<?> response) {
                log.debug("接口业务结果 handler={}.{} code={}", className, methodName, response.getCode());
            }
            long duration = System.currentTimeMillis() - startTime;

            if (duration > slowThreshold) {
                LogHelper.slow("[性能监控] Controller层慢方法：{}.{}, 耗时：{}ms, 阈值：{}ms",
                        className, methodName, duration, slowThreshold);
            } else {
                LogHelper.debug("[性能监控] Controller方法：{}.{}, 耗时：{}ms",
                        className, methodName, duration);
            }

            return result;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[性能监控] Controller层方法异常：{}.{}, 耗时：{}ms",
                    className, methodName, duration);
            throw e;
        }
    }
}