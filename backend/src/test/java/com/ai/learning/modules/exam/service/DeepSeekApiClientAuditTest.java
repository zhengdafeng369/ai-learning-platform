package com.ai.learning.modules.exam.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ai.learning.modules.cost.AiCostOperations;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class DeepSeekApiClientAuditTest {
    @Test
    void recordsFailureStatusWithoutPayloadOrCredential() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var appender = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(DeepSeekApiClient.class);
        appender.start();
        logger.addAppender(appender);
        try {
            server.createContext("/chat/completions", exchange -> {
                try (exchange) {
                    exchange.getRequestBody().readAllBytes();
                    byte[] body = "fixture-private-response".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(403, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            var client = new DeepSeekApiClient(mock(AiCostOperations.class));
            ReflectionTestUtils.setField(client, "apiKey", "fixture-private-token");
            ReflectionTestUtils.setField(client, "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
            client.init();
            var error = assertThrows(RuntimeException.class, () -> client.chatWithImages(
                    "mock-model", "fixture-system-text", "fixture-private-prompt", List.of(), List.of()));
            assertTrue(error.getMessage().contains("403"));
            assertFalse(error.getMessage().contains("fixture-private-response"));
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
            assertTrue(logs.contains("DeepSeek 请求开始"));
            assertTrue(logs.contains("status=403"));
            assertFalse(logs.contains("fixture-private"));
        } finally {
            server.stop(0);
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
