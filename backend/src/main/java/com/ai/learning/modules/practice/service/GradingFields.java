package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.question.vo.QuestionVO.KnowledgeAssessment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 批改结果中 JSON 字段的解析工具：把 ocr-service 回传的知识点、证据、解题步骤等 JSON 串
 * 转成结构化对象，供结果页与报告使用。
 *
 * <p>容错策略：字段为空、不是合法 JSON 或不是数组时一律返回空集合，不抛异常；
 * 单个元素的非法取值（如 outcome 不在允许枚举内、缺少名称）直接跳过该元素，
 * 因此调用方不能用「返回空」推断上游一定没有数据，需要区分时请先看原始字段。</p>
 */
@Component
@RequiredArgsConstructor
public class GradingFields {
    private final ObjectMapper json;

    /**
     * 解析知识点标注，元素可为纯字符串（只取名称）或含 name/mastery_level/outcome 的对象。
     * 同名知识点只保留首次出现的一条，返回顺序与输入一致。
     *
     * @param value JSON 数组字符串，可为空
     * @return 只读列表，无有效元素时为空列表
     */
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

    /**
     * 解析单题的知识点作答证据。
     *
     * <p>outcome 只接受 correct/wrong/blank/uncertain，其它取值整条丢弃（属于上游脏数据，不做猜测性修正）；
     * application_complexity 非整数时置为 null。</p>
     */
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

    /**
     * 解析解题步骤，只保留非空白文本元素，顺序即展示顺序。
     */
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
