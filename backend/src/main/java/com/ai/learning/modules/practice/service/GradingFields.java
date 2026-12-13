package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

@Component
@RequiredArgsConstructor
public class GradingFields {
    private final ObjectMapper json;

    public List<KnowledgeAssessment> points(String value) {
        var result = new LinkedHashMap<String, KnowledgeAssessment>();
        for (JsonNode item : array(value)) {
            String name = (item.isTextual() ? item.asText() : item.path("name").asText()).strip();
            String level = item.path("mastery_level").asText("").strip();
            String outcome = item.path("outcome").asText("").strip();
            if (!name.isEmpty()) result.putIfAbsent(name, new KnowledgeAssessment(name, level, outcome));
        }
        return List.copyOf(result.values());
    }

    public record PointEvidence(String knowledgeId, String name, String subquestion, String outcome,
                                String basis, Integer complexity) {}

    public List<PointEvidence> pointEvidence(String value) {
        var result = new ArrayList<PointEvidence>();
        for (JsonNode item : array(value)) {
            String outcome = item.path("outcome").asText();
            if (!List.of("correct", "wrong", "blank", "uncertain").contains(outcome)) continue;
            var level = item.path("application_complexity");
            result.add(new PointEvidence(item.path("knowledge_id").asText(), item.path("name").asText(),
                    item.path("subquestion").asText(), outcome, item.path("evidence").asText(),
                    level.isInt() ? level.asInt() : null));
        }
        return result;
    }

    public List<String> steps(String value) {
        var result = new ArrayList<String>();
        for (JsonNode item : array(value)) {
            if (item.isTextual() && !item.asText().isBlank()) result.add(item.asText());
        }
        return result;
    }

    private Iterable<JsonNode> array(String value) {
        if (value == null || value.isBlank()) return List.of();
        try {
            JsonNode tree = json.readTree(value);
            return tree != null && tree.isArray() ? tree : List.of();
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            return List.of();
        }
    }
}
