package com.ai.learning;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 后端应用启动入口。
 * <p>
 * 组件扫描与自动配置均以 {@code com.ai.learning} 为根包，新增模块放在该包下即可被扫描到。
 * 启动前必须显式提供密钥类配置（JWT 签名密钥、AES 密钥等），缺失或沿用示例默认值时
 * {@code JwtUtil}/{@code AesUtil} 会直接抛错终止启动，这是有意为之的安全约束，不要改成静默降级。
 */
@SpringBootApplication

public class AiLearningApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiLearningApplication.class, args);
    }

}
