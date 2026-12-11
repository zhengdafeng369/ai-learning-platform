package com.ai.learning.framework.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 性能监控注解
 * 标注需要监控执行时间的方法
 *
 * 使用示例：
 * <pre>
 * @Monitor(threshold = 1000, description = "用户数据查询", logParams = true, logResult = false)
 * public User getUserById(Long id) {
 *     // 业务逻辑
 * }
 * </pre>
 *
 * @author system
 * @since 2024-07-02
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Monitor {

    /**
     * 执行时间阈值（毫秒）
     * 超过此阈值会记录警告日志
     * 默认值：1000ms
     */
    long threshold() default 1000;

    /**
     * 方法描述
     * 用于日志中标识方法用途
     */
    String description() default "";

    /**
     * 是否记录方法参数
     * true：记录方法参数到日志
     * false：不记录方法参数（避免敏感信息泄露）
     * 默认值：true
     */
    boolean logParams() default true;

    /**
     * 是否记录返回值
     * true：记录方法返回值到日志
     * false：不记录返回值（避免敏感信息泄露或返回值过大）
     * 默认值：false
     */
    boolean logResult() default false;

    /**
     * 是否启用性能监控
     * false：不监控该方法
     * 默认值：true
     */
    boolean enabled() default true;
}