package com.ai.learning.modules.exam.service;

import cn.hutool.json.JSONArray;
import com.ai.learning.modules.cost.AiCostOperations;
import lombok.RequiredArgsConstructor;
import cn.hutool.json.JSONObject;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class AliApiClient {

    @Value("${aliyah.dashscope.api-key}")
    private String apiKey;

    @Value("${aliyah.dashscope.base-url}")
    private String baseUrl;

    @Value("${aliyah.dashscope.vision-model}")
    private String defaultModel;

    private final AiCostOperations costs;
    private OkHttpClient client;

    @PostConstruct
    public void init() {
        // 作用：使用 OkHttp 拦截器记录模型请求的生命周期。
        // 目的：串联诊断日志，排除授权头、提示词和响应正文。
        client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    String callId = java.util.UUID.randomUUID().toString();
                    long start = System.nanoTime();
                    log.info("百炼请求开始 call_id={} method={}", callId, chain.request().method());
                    try {
                        Response response = chain.proceed(chain.request());
                        log.info("百炼响应收到 call_id={} status={} duration_ms={}", callId, response.code(),
                                (System.nanoTime() - start) / 1_000_000);
                        return response;
                    } catch (IOException error) {
                        log.warn("百炼请求失败 call_id={} duration_ms={} type={}", callId,
                                (System.nanoTime() - start) / 1_000_000, error.getClass().getSimpleName());
                        throw error;
                    }
                })
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    /**
     * 调用阿里云通义千问视觉模型（兼容OpenAI格式）
     */
    public String chatWithImages(String model,
                                 String systemPrompt,
                                 String userPrompt,
                                 List<String> paperBase64List,
                                 List<String> answerBase64List) {
        // 如果调用时未指定模型，使用配置的默认视觉模型
        if (model == null || model.isEmpty()) {
            model = defaultModel;
        }

        JSONArray messages = new JSONArray();

        // 系统消息
        JSONObject sysMsg = new JSONObject();
        sysMsg.set("role", "system");
        sysMsg.set("content", systemPrompt);
        messages.add(sysMsg);

        // 用户消息（文本 + 图片）
        JSONObject userMsg = new JSONObject();
        userMsg.set("role", "user");
        JSONArray contentParts = new JSONArray();

        // 文本
        contentParts.add(new JSONObject() {{
            set("type", "text");
            set("text", userPrompt);
        }});

        // 试卷图片（按顺序）
        for (int i = 0; i < paperBase64List.size(); i++) {
            contentParts.add(buildImagePart(paperBase64List.get(i)));
        }
        // 答题卡图片（按顺序）
        for (int i = 0; i < answerBase64List.size(); i++) {
            contentParts.add(buildImagePart(answerBase64List.get(i)));
        }

        userMsg.set("content", contentParts);
        messages.add(userMsg);

        // 请求体
        JSONObject requestBody = new JSONObject();
        requestBody.set("model", model);
        requestBody.set("messages", messages);
        requestBody.set("temperature", 0.1);
        requestBody.set("max_tokens", 4096);

        Request request = new Request.Builder()
                .url(baseUrl + "/chat/completions")
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(requestBody.toString(), MediaType.parse("application/json")))
                .build();

        JSONObject result = null;
        try (Response response = client.newCall(request).execute()) {
            String responseBody = response.body() != null ? response.body().string() : "";
            if (!response.isSuccessful()) {
                throw new IllegalStateException("百炼视觉接口返回 HTTP " + response.code());
            }
            result = new JSONObject(responseBody);
            JSONArray choices = result.getJSONArray("choices");
            return choices.getJSONObject(0)
                    .getJSONObject("message")
                    .getStr("content");
        } catch (IOException e) {
            log.error("阿里云视觉API网络异常", e);
            throw new RuntimeException("Aliyun Vision API call failed", e);
        } finally {
            costs.call(model, result);
        }
    }

    public String chatText(String model, String systemPrompt, String input) {
        return chatText(model, systemPrompt, input, 1800);
    }

    public String chatText(String model, String systemPrompt, String input, int maxTokens) {
        JSONObject payload = new JSONObject();
        payload.set("model", model);
        payload.set("messages", List.of(
                java.util.Map.of("role", "system", "content", systemPrompt),
                java.util.Map.of("role", "user", "content", input)));
        payload.set("response_format", java.util.Map.of("type", "json_object"));
        payload.set("temperature", 0.2);
        payload.set("max_tokens", maxTokens);
        Request request = new Request.Builder()
                .url(baseUrl + "/chat/completions")
                .addHeader("Authorization", "Bearer " + apiKey)
                .post(RequestBody.create(payload.toString(), MediaType.parse("application/json")))
                .build();
        Call call = client.newCall(request);
        call.timeout().timeout(22, TimeUnit.SECONDS);
        JSONObject result = null;
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("学习计划模型响应异常，HTTP " + response.code());
            }
            result = new JSONObject(response.body().string());
            return result.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getStr("content");
        } catch (IOException e) {
            throw new IllegalStateException("学习计划模型网络请求失败", e);
        } finally {
            costs.call(model, result);
        }
    }

    // 构造图片部分（阿里云支持 image_url 和 base64）
    private JSONObject buildImagePart(String base64Image) {
        // 确保是完整的 data URI
        String url;
        if (base64Image.startsWith("data:")) {
            url = base64Image;
        } else {
            url = "data:image/jpeg;base64," + base64Image;
        }
        return new JSONObject() {{
            set("type", "image_url");
            set("image_url", new JSONObject() {{
                set("url", url);
            }});
        }};
    }
}
