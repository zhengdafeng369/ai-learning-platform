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

/**
 * DeepSeek 视觉/文本模型客户端，兼容 OpenAI 的 /chat/completions 协议。
 *
 * <p>这是按调用次数计费的外部接口，每次调用都会在 finally 中通过 {@link AiCostOperations#call} 记账，
 * 因此不允许在循环里无节制重试，也不要新增绕过成本记录的方法。API Key 与地址来自配置
 * deepseek.*，缺失时会在运行时以 401/连接失败暴露，不要写死在代码里。</p>
 *
 * <p>日志约定：拦截器只打印 call_id、方法、耗时与状态码，禁止在日志中输出 Authorization、
 * 提示词或响应正文，避免泄露试题与学生作答内容。超时：连接 30s、读 120s、写 60s，文本接口额外收紧到 22s。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeepSeekApiClient {

    @Value("${deepseek.api-key:}")
    private String apiKey;

    @Value("${deepseek.base-url:https://api.deepseek.com}")
    private String baseUrl;

    @Value("${deepseek.vision-model:deepseek-flash}")
    private String defaultModel;

    private final AiCostOperations costs;
    private OkHttpClient client;

    /**
     * 初始化 HTTP 客户端，注册只记录元数据的诊断拦截器。
     * 由 Spring 在 Bean 构造后调用一次，不要在业务代码里重复调用，否则会导致客户端被替换。
     */
    @PostConstruct
    public void init() {
        // 作用：使用 OkHttp 拦截器记录模型请求的生命周期。
        // 目的：串联诊断日志，排除授权头、提示词和响应正文。
        client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    String callId = java.util.UUID.randomUUID().toString();
                    long start = System.nanoTime();
                    log.info("DeepSeek 请求开始 call_id={} method={}", callId, chain.request().method());
                    try {
                        Response response = chain.proceed(chain.request());
                        log.info("DeepSeek 响应收到 call_id={} status={} duration_ms={}", callId, response.code(),
                                (System.nanoTime() - start) / 1_000_000);
                        return response;
                    } catch (IOException error) {
                        log.warn("DeepSeek 请求失败 call_id={} duration_ms={} type={}", callId,
                                (System.nanoTime() - start) / 1_000_000, error.getClass().getSimpleName());
                        throw error;
                    }
                })
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    /** 文本接口使用 /v1/chat/completions；视觉接口沿用 DeepSeek 官方 /chat/completions。 */
    private String chatUrl(boolean text) {
        String base = baseUrl.replaceAll("/+$", "");
        if (text && !base.endsWith("/v1")) base += "/v1";
        return base + "/chat/completions";
    }

    /**
     * 调用 DeepSeek 视觉模型（兼容 OpenAI 格式）
     *
     * <p>把试卷图与答题卡图按传入顺序拼进同一条 user 消息（先试卷后答题卡），提示词原样透传，
     * temperature 固定 0.1、max_tokens 固定 4096，属于识别场景的稳定取值，不要随意调整。</p>
     *
     * @param model             模型名，为 null 或空串时回落到配置的默认视觉模型
     * @param systemPrompt      系统提示词
     * @param userPrompt        用户提示词
     * @param paperBase64List   试卷图片的 base64（可带 data URI 前缀），无图时传空列表而非 null
     * @param answerBase64List  答题卡图片的 base64，无图时传空列表而非 null
     * @return 模型返回的首个 choice 的文本内容；choices 为空或结构不符时抛 NPE/索引越界
     * @throws IllegalStateException 接口返回非 2xx
     * @throws RuntimeException      IO 异常（网络中断、超时）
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
                .url(chatUrl(false))
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(requestBody.toString(), MediaType.parse("application/json")))
                .build();

        JSONObject result = null;
        try (Response response = client.newCall(request).execute()) {
            String responseBody = response.body() != null ? response.body().string() : "";
            if (!response.isSuccessful()) {
                throw new IllegalStateException("DeepSeek 视觉接口返回 HTTP " + response.code());
            }
            result = new JSONObject(responseBody);
            JSONArray choices = result.getJSONArray("choices");
            return choices.getJSONObject(0)
                    .getJSONObject("message")
                    .getStr("content");
        } catch (IOException e) {
            log.error("DeepSeek 视觉 API 网络异常", e);
            throw new RuntimeException("DeepSeek Vision API call failed", e);
        } finally {
            costs.call(model, result);
        }
    }

    /**
     * 纯文本对话，使用默认 max_tokens = 1800，适用于学习计划、题目讲解等短文本场景。
     *
     * @param model        模型名，由调用方显式指定，不做默认回落
     * @param systemPrompt 系统提示词
     * @param input        用户输入
     * @return 模型返回的文本内容
     */
    public String chatText(String model, String systemPrompt, String input) {
        return chatText(model, systemPrompt, input, 1800);
    }

    /**
     * 纯文本对话，强制 response_format = json_object，调用方需保证提示词要求输出 JSON。
     *
     * <p>单次请求超时被显式收紧到 22 秒（同步接口的上游调用限制），因此本方法不适合生成大段内容；
     * 调用计数在 finally 中上报，即使失败也会产生一次计费记录。</p>
     *
     * @param model        模型名，直接透传，不做默认回落（传 null 会被服务端拒绝）
     * @param systemPrompt 系统提示词
     * @param input        用户输入
     * @param maxTokens    输出 token 上限
     * @return 模型返回的 JSON 文本（字符串，未解析）
     * @throws IllegalStateException 响应非 2xx、响应体为空或网络异常
     */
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
                .url(chatUrl(true))
                .addHeader("Authorization", "Bearer " + apiKey)
                .post(RequestBody.create(payload.toString(), MediaType.parse("application/json")))
                .build();
        Call call = client.newCall(request);
        call.timeout().timeout(22, TimeUnit.SECONDS);
        JSONObject result = null;
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("DeepSeek 模型响应异常，HTTP " + response.code());
            }
            result = new JSONObject(response.body().string());
            return result.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getStr("content");
        } catch (IOException e) {
            throw new IllegalStateException("DeepSeek 模型网络请求失败", e);
        } finally {
            costs.call(model, result);
        }
    }

    // 构造图片部分（DeepSeek 支持 image_url 和 base64）
    /**
     * 把 base64 图片包装成 OpenAI 兼容的 image_url 片段；已带 data: 前缀的原文返回，
     * 否则按 image/jpeg 补全 MIME，因此非 JPEG 内容需要调用方自行传入完整 data URI。
     */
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
