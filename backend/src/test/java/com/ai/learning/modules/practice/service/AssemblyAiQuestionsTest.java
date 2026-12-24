package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.auth.service.AuthLimits;
import com.ai.learning.modules.exam.service.DeepSeekApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssemblyAiQuestionsTest {
    @Test
    void retriesOnlyMissingSlotsAfterIncompleteResponse() throws Exception {
        var client = mock(DeepSeekApiClient.class);
        var service = new AssemblyAiQuestions(client, mock(AuthLimits.class), new ObjectMapper());
        var json = new ObjectMapper();
        when(client.chatText(any(), anyString(), anyString(), eq(3000))).thenAnswer(call -> {
            var slots = json.readTree(call.getArgument(2, String.class)).path("slots");
            if (slots.size() == 1) assertEquals(2, slots.get(0).path("id").asInt());
            return slots.size() == 2 ? question(1, "计算 2 + 3") : question(2, "计算 4 + 1");
        });
        try {
            var result = service.generate("teacher", List.of(
                    new AssemblyPreview.Slot(1, "填空题", "基础", "整数加法"),
                    new AssemblyPreview.Slot(2, "填空题", "基础", "整数加法")), new HashSet<>(), "JHighSchool_Math");
            assertEquals("计算 2 + 3", result.get(1).stem());
            assertEquals("计算 4 + 1", result.get(2).stem());
            verify(client, times(2)).chatText(any(), anyString(), anyString(), eq(3000));
        } finally {
            service.shutdown();
        }
    }

    private String question(int id, String stem) {
        return """
                {"questions":[{"id":%d,"stem":"%s","answer":"5","explanation":"相加得 5","choices":[]}]}
                """.formatted(id, stem);
    }
}
