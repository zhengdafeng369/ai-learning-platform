package com.ai.learning.framework.config;

/**
 * Redis 配置的占位类。
 * <p>
 * 当前为空实现，缓存与序列化沿用 Spring Boot 自动配置（连接信息见 {@code spring.redis.*}）。
 * 需要自定义序列化器、缓存管理器或 key 前缀时在此补 {@code @Configuration}/{@code @Bean}；
 * 注意改动序列化方式会让已有缓存不可读，上线前需评估是否需要清空缓存。
 */
public class RedisConfig {
}
