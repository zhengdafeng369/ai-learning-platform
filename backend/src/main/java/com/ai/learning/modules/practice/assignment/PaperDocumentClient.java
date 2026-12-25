package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 调用 ocr-service 的试卷文档解析接口（原生 PDF / Word → 题目列表）。
 *
 * <p>只做文本抽取与规则切分，不涉及批改；解析失败时把 Python 侧的可读原因原样抛给教师。
 * 地址与内部密钥通过 practice.document-parse-url / practice.document-parse-key 配置。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaperDocumentClient {
    private final ObjectMapper json;

    @Value("${practice.document-parse-url:http://127.0.0.1:8000/api/ocr/parse-paper}")
    private String parseUrl;

    @Value("${practice.document-parse-key:}")
    private String apiKey;

    /**
     * 解析上传的试卷文件。
     *
     * @param file 教师上传的原生 PDF 或 DOCX，大小上限由控制器先行校验
     * @return 「大题 → 材料 → 小问」分组；扫描件或无可识别题目时抛业务异常
     */
    public List<ClassPaperAssignments.ParsedGroup> parse(MultipartFile file) {
        byte[] body;
        try {
            body = file.getBytes();
        } catch (IOException error) {
            throw new BusinessException("读取上传文件失败");
        }
        if (body.length == 0) throw new BusinessException("上传文件为空");

        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        // 图片型 PDF 会逐页走本地优先/火山兜底切题路由，10 页可能需要数分钟，读超时必须给足。
        factory.setReadTimeout(600000);
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (apiKey != null && !apiKey.isBlank()) headers.set("X-API-Key", apiKey);

        var form = new org.springframework.util.LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(body) {
            @Override public String getFilename() { return file.getOriginalFilename(); }
        });
        try {
            String response = new RestTemplate(factory).postForObject(parseUrl, new HttpEntity<>(form, headers), String.class);
            return readGroups(json.readTree(response == null ? "{}" : response));
        } catch (RestClientResponseException error) {
            log.warn("试卷解析失败 status={}", error.getRawStatusCode());
            throw new BusinessException(readReason(error.getResponseBodyAsString()));
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            log.error("试卷解析请求异常", error);
            throw new BusinessException("试卷解析服务不可用，请稍后重试");
        }
    }

    private List<ClassPaperAssignments.ParsedGroup> readGroups(JsonNode root) throws IOException {
        List<ClassPaperAssignments.ParsedGroup> groups = new ArrayList<>();
        JsonNode nodes = root.path("groups");
        if (nodes.isArray()) {
            for (JsonNode node : nodes) {
                JsonNode quality = node.path("quality");
                groups.add(new ClassPaperAssignments.ParsedGroup(
                        node.path("title").asText(""),
                        node.path("material").asText(""),
                        readQuestions(node.path("questions")),
                        quality.isMissingNode() || quality.isNull() ? null : quality));
            }
        }
        if (groups.isEmpty()) {
            // 兼容只返回扁平 questions 的旧版本 ocr-service。
            List<ClassPaperAssignments.ParsedQuestion> questions = readQuestions(root.path("questions"));
            if (!questions.isEmpty()) groups.add(new ClassPaperAssignments.ParsedGroup("", "", questions, null));
        }
        if (groups.stream().allMatch(group -> group.questions().isEmpty())) throw new BusinessException(
                "未识别到题目：可能是扫描件，或题号不是行首「1.」「1、」这类编号，请改用拍照上传");
        return groups;
    }

    private List<ClassPaperAssignments.ParsedQuestion> readQuestions(JsonNode items) throws IOException {
        List<ClassPaperAssignments.ParsedQuestion> questions = new ArrayList<>();
        if (!items.isArray()) return questions;
        for (JsonNode item : items) {
            List<String> choices = new ArrayList<>();
            item.path("choices").forEach(choice -> choices.add(choice.asText()));
            questions.add(new ClassPaperAssignments.ParsedQuestion(
                    item.path("no").asInt(questions.size() + 1),
                    item.path("type").asText("解答题"),
                    item.path("stem").asText(""),
                    choices,
                    item.path("answer").asText(""),
                    item.path("score").asDouble(5),
                    item.path("question_key").asText("")));
        }
        return questions;
    }

    /** 取 Python 侧 detail 字段作为提示；没有就返回通用文案。 */
    private String readReason(String body) {
        try {
            JsonNode root = json.readTree(body == null ? "{}" : body);
            String detail = root.path("detail").asText("");
            if (!detail.isBlank()) return detail;
        } catch (IOException ignored) {
            // 解析失败时退回通用文案
        }
        return "试卷解析失败，请检查文件格式";
    }
}
