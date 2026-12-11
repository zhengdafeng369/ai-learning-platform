package com.ai.learning.modules.practice.realtime;

import com.ai.learning.framework.config.SecurityConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableScheduling
@EnableWebSocket
@RequiredArgsConstructor
public class PracticeSocketConfig implements WebSocketConfigurer {
    private final PracticeStatusSocket socket;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/api/practice/events/stream").setAllowedOrigins(SecurityConfig.ALLOWED_ORIGINS);
    }
}
