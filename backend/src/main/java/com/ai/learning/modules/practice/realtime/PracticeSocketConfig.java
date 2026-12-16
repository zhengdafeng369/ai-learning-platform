package com.ai.learning.modules.practice.realtime;

import com.ai.learning.framework.config.SecurityConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 注册练习批改状态的 WebSocket 端点 /api/practice/events/stream。
 *
 * <p>只负责路由与跨域白名单（SecurityConfig.ALLOWED_ORIGINS），鉴权不在握手阶段完成，
 * 而是由 PracticeStatusSocket 在收到首帧 token 消息时校验；跨域名单不要在此处放宽为 *。</p>
 */
@Configuration
@EnableScheduling
@EnableWebSocket
@RequiredArgsConstructor
public class PracticeSocketConfig implements WebSocketConfigurer {
    private final PracticeStatusSocket socket;

    /**
     * 把批改状态处理器注册到 {@code /api/practice/events/stream}，并限定跨域白名单。
     * <p>
     * 无业务副作用：只做路由与跨域配置；鉴权由处理器在收到首帧 token 时完成，
     * 跨域名单沿用 SecurityConfig.ALLOWED_ORIGINS，不要在此放宽为 *。
     *
     * @param registry WebSocket 处理器注册表
     */
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/api/practice/events/stream").setAllowedOrigins(SecurityConfig.ALLOWED_ORIGINS);
    }
}
