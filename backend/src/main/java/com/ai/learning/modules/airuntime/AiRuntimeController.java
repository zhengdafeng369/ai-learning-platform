package com.ai.learning.modules.airuntime;

import com.ai.learning.framework.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;

/**
 * AI 运行配置管理（仅平台超级管理员可访问，路径前缀 /api/saas/ai-runtime）。
 *
 * <p>管理三件事：① 开放式学科白名单（决定哪些「学段+学科」可上传批改）；
 * ② 短信开关；③ OCR 链路诊断（仅火山引擎）。配置落 t_ai_runtime_settings 单行记录，
 * 用 {@code revision} 做乐观锁：客户端提交的 revision 与库中不一致时返回 409，避免多人覆盖。</p>
 *
 * <p>OCR 链路固定为火山引擎，不再提供其他供应商切换；管理端仍可主动触发火山切题连通性探测。
 * 诊断调用会带 Java 端 traceId 与令牌访问 OCR 服务，日志只记 route/status/耗时，不打印令牌。</p>
 */
@lombok.extern.slf4j.Slf4j
@RestController
@RequestMapping("/api/saas/ai-runtime")
@RequiredArgsConstructor
public class AiRuntimeController {
    private static final String VOLCENGINE = "volcengine";
    private static final Set<String> OPERATIONS = Set.of("route_volcengine");
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;

    public record SubjectSwitch(String subject, boolean enabled) {}

    /**
     * 读取已开放的「学段+学科」白名单，决定哪些学科允许上传批改。
     * <p>
     * 仅平台超级管理员可调用；只读，不写库。
     *
     * @return 当前开放的学科编码列表
     * @throws ResponseStatusException 非超级管理员返回 403
     */
    @GetMapping("/subjects")
    public Result<java.util.List<String>> subjects() {
        requirePlatformAdmin();
        return Result.success(subjects.enabled());
    }

    /**
     * 开关某个学科的上传批改入口。
     * <p>
     * 仅平台超级管理员可调用；副作用：写库更新学科白名单，下一次批改请求立即生效。
     *
     * @param change 学科编码与目标开关状态
     * @return 空结果
     * @throws ResponseStatusException 非超级管理员返回 403；学科编码不可识别时由下层抛业务异常
     */
    @PutMapping("/subjects")
    public Result<Void> updateSubject(@RequestBody SubjectSwitch change) {
        requirePlatformAdmin();
        subjects.setOpen(change.subject(), change.enabled());
        return Result.success();
    }

    private final JdbcTemplate db;
    private final com.ai.learning.modules.auth.service.PhoneChallenges phones;

    public record SmsSwitch(Boolean enabled) {}

    /**
     * 查询短信验证码通道的当前模式（是否启用、走哪条通道）。
     * <p>
     * 仅平台超级管理员可调用；只读，不写库。
     *
     * @return 短信通道模式
     * @throws ResponseStatusException 非超级管理员返回 403
     */
    @GetMapping("/sms")
    public Result<com.ai.learning.modules.auth.service.PhoneChallenges.Mode> sms() {
        requirePlatformAdmin();
        return Result.success(phones.mode());
    }

    /**
     * 开关短信验证码通道，并记录操作人。
     * <p>
     * 仅平台超级管理员可调用；副作用：写库更新短信开关，影响注册/登录的验证码下发。
     *
     * @param change 目标开关状态，null 视为未选择
     * @return 变更后的短信通道模式
     * @throws ResponseStatusException 非超级管理员返回 403；未选择开关状态返回 400
     */
    @PutMapping("/sms")
    public Result<com.ai.learning.modules.auth.service.PhoneChallenges.Mode> sms(@RequestBody SmsSwitch change) {
        long user = requirePlatformAdmin();
        if (change.enabled() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择短信开关状态");
        return Result.success(phones.setEnabled(change.enabled(), user));
    }

    private final HttpClient probeClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Value("${ai.runtime.worker-url:${AI_RUNTIME_WORKER_URL:http://127.0.0.1:8000}}")
    private String workerUrl;
    @Value("${AI_RUNTIME_PROBE_TOKEN:}")
    private String probeToken;
    @Value("${AI_RUNTIME_WORKER_API_KEY:}")
    private String workerApiKey;

    public record Settings(String paperProvider, Boolean answerMatchAi, Long revision, LocalDateTime updatedAt) {}

    /**
     * 读取 AI 运行配置单行记录（OCR 链路、答案匹配开关、revision 与更新时间）。
     * <p>
     * 仅平台超级管理员可调用；只读，不写库。paperProvider 固定返回 volcengine。
     *
     * @return 当前配置，含用于乐观锁的 revision
     * @throws ResponseStatusException 非超级管理员返回 403
     */
    @GetMapping
    public Result<Settings> get() {
        requirePlatformAdmin();
        return Result.success(read());
    }

    /**
     * 保存 AI 运行配置，用 revision 做乐观锁。
     * <p>
     * 仅平台超级管理员可调用。副作用：写库更新 t_ai_runtime_settings 单行记录并将 revision 加 1。
     * OCR 链路固定为火山引擎，旧库中遗留的 paper_provider 值会在此处被归一到 volcengine。
     *
     * @param settings 目标配置，paperProvider 必须是 volcengine，answerMatchAi 与 revision 不可为空
     * @return 保存后的配置（revision 已递增）
     * @throws ResponseStatusException 非超级管理员返回 403；参数缺失或链路非法返回 400；
     *                                 revision 与库中不一致（含并发被抢先）返回 409；
     *                                 非火山引擎链路返回 400
     */
    @PutMapping
    @Transactional
    public Result<Settings> update(@RequestBody Settings settings) {
        long user = requirePlatformAdmin();
        String route = settings.paperProvider();
        if (!VOLCENGINE.equals(route) || settings.answerMatchAi() == null
                || settings.revision() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "OCR 链路配置无效");
        }
        Settings current = read();
        if (!current.revision().equals(settings.revision())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "配置已更新，请重新加载后保存");
        }
        int changed = db.update("""
                UPDATE t_ai_runtime_settings SET paper_provider='volcengine',
                    handwriting_provider='volcengine', figure_mode='volcengine',
                    answer_match_ai=?, vision_fallback=FALSE,
                    revision=revision+1, updated_by=?, updated_at=CURRENT_TIMESTAMP
                WHERE id=1 AND revision=?
                """, settings.answerMatchAi(), user, settings.revision());
        if (changed != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "配置已更新，请重新加载后保存");
        }
        return Result.success(read());
    }

    public record Probe(String operation, boolean available, Instant checkedAt, Integer elapsedMs, String message) {}

    /**
     * 列出各 OCR 接口最近一次连通性探测结果（t_ai_provider_probe）。
     * <p>
     * 仅平台超级管理员可调用；只读，不触发外部请求。切换链路前的 10 分钟有效性判定即基于这批记录。
     *
     * @return 按 operation 排序的探测结果
     * @throws ResponseStatusException 非超级管理员返回 403
     */
    @GetMapping("/probes")
    public Result<List<Probe>> probes() {
        requirePlatformAdmin();
        return Result.success(db.query("""
                SELECT operation, available, checked_at, elapsed_ms, message
                FROM t_ai_provider_probe WHERE operation='route_volcengine' ORDER BY operation
                """, (rs, n) -> new Probe(rs.getString(1), rs.getBoolean(2),
                rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(4, Integer.class), rs.getString(5))));
    }

    /**
     * 触发一次指定 OCR 接口的连通性探测，并写入探测记录。
     * <p>
     * 仅平台超级管理员可调用。副作用：向 OCR 服务发起外部请求（route_* 探测超时更长）；
     * 结果 upsert 到 t_ai_provider_probe，且只在本次 checked_at 不早于库中记录时才覆盖，
     * 失败时还会写一条面向超级管理员的系统告警（同一标题 6 小时内只发一次）。不占用业务额度。
     *
     * @param operation 探测目标，必须属于固定白名单（识别/切割/文档分析/route_* 等）
     * @return 本次探测结果；上游失败时返回 available=false 及失败原因，而非抛出上游错误
     * @throws ResponseStatusException 非超级管理员返回 403；operation 不在白名单返回 400
     */
    @PostMapping("/test/{operation}")
    public Result<Probe> test(@PathVariable String operation) {
        requirePlatformAdmin();
        if (!OPERATIONS.contains(operation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "未知 OCR 接口");
        }
        Probe probe;
        try {
            JsonNode report = diagnostics("/test/" + operation, true);
            if (!report.path("available").isBoolean() || !operation.equals(report.path("operation").asText()))
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 服务返回了无效的诊断结果");
            probe = new Probe(operation, report.get("available").asBoolean(), Instant.parse(report.path("checkedAt").asText()),
                    report.path("elapsedMs").isInt() ? report.get("elapsedMs").asInt() : null,
                    report.path("message").asText("诊断结果未提供说明"));
        } catch (ResponseStatusException | DateTimeParseException error) {
            String message = error instanceof ResponseStatusException upstream ? upstream.getReason() : "OCR 诊断响应时间无效";
            probe = new Probe(operation, false, Instant.now(), null, message);
            notifyDiagnosticFailure();
        }
        String message = probe.message();
        if (message.length() > 300) message = message.substring(0, 300);
        db.update("""
                INSERT INTO t_ai_provider_probe (operation, available, checked_at, elapsed_ms, message)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    available=IF(VALUES(checked_at)>=checked_at,VALUES(available),available),
                    elapsed_ms=IF(VALUES(checked_at)>=checked_at,VALUES(elapsed_ms),elapsed_ms),
                    message=IF(VALUES(checked_at)>=checked_at,VALUES(message),message),
                    checked_at=GREATEST(VALUES(checked_at),checked_at)
                """, operation, probe.available(), LocalDateTime.ofInstant(probe.checkedAt(), ZoneOffset.UTC), probe.elapsedMs(), message);
        return Result.success(probe);
    }

    private void notifyDiagnosticFailure() {
        String title = "AI 服务告警｜诊断服务不可用";
        db.update("""
                INSERT INTO t_system_notice (scope_id, audience, title, body)
                SELECT 0, 'SUPER_ADMIN', ?, 'AI 成本核算未能连接或校验诊断服务。请检查批改服务、两端诊断凭证和最近探测结果。'
                WHERE NOT EXISTS (
                    SELECT 1 FROM t_system_notice WHERE scope_id=0 AND audience='SUPER_ADMIN'
                      AND title=? AND created_at>=NOW()-INTERVAL 6 HOUR
                )
                """, title, title);
    }

    private JsonNode diagnostics(String path, boolean test) {
        if (probeToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "管理服务未配置 OCR 诊断令牌");
        }
        // 作用：记录 Java 到 Python 诊断请求的开始、回应和失败类型。
        // 目的：按 Java 请求 traceId 排查服务联动，省略令牌和正文。
        long started = System.nanoTime();
        log.info("OCR 诊断请求 method={} route={}", test ? "POST" : "GET", path);
        try {
            var request = HttpRequest.newBuilder(
                    URI.create(workerUrl.replaceAll("/+$", "") + "/internal/ai-runtime" + path))
                    .header("X-Runtime-Probe-Token", probeToken)
                    .timeout(Duration.ofSeconds(path.startsWith("/test/route_") ? 80 : 28));
            if (!workerApiKey.isBlank()) request.header("X-API-Key", workerApiKey);
            if (test) request.POST(HttpRequest.BodyPublishers.noBody());
            var response = probeClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
            log.info("OCR 诊断响应 route={} status={} duration_ms={}",
                    path, response.statusCode(), (System.nanoTime() - started) / 1_000_000);
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 服务拒绝诊断请求，请核对两端鉴权配置");
            }
            if (response.statusCode() != 200) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 服务未返回诊断结果");
            }
            return new ObjectMapper().readTree(response.body());
        } catch (InterruptedException error) {
            log.warn("OCR 诊断中断 route={}", path);
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 诊断请求已中断");
        } catch (IOException | IllegalArgumentException error) {
            log.warn("OCR 诊断失败 route={} type={}", path, error.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 诊断服务暂不可达");
        }
    }

    /**
     * 把本控制器的 {@code ResponseStatusException} 转成统一响应体，保留原 HTTP 状态码。
     * <p>
     * 只用于本控制器：避免这些行级状态码（403/409/412/502/503）被全局异常处理器折成 500。
     *
     * @param error 业务状态异常，reason 作为 message 返回
     * @return 状态码与异常一致的统一失败响应
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Result<?>> handleSettingsError(ResponseStatusException error) {
        int status = error.getStatus().value();
        return ResponseEntity.status(status).body(Result.error(status, error.getReason()));
    }

    private Settings read() {
        return db.queryForObject("""
                SELECT answer_match_ai, revision, updated_at
                FROM t_ai_runtime_settings WHERE id=1
                """, (rs, row) -> {
            return new Settings(VOLCENGINE, rs.getBoolean("answer_match_ai"),
                    rs.getLong("revision"), rs.getObject("updated_at", LocalDateTime.class));
        });
    }

    private long requirePlatformAdmin() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if ("SUPER_ADMIN".equals(TenantContext.getTenantName()) && auth != null
                && auth.getPrincipal() instanceof Long user) {
            return user;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅平台管理员可管理 AI 运行配置");
    }
}
