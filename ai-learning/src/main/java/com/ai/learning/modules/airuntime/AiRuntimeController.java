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

@lombok.extern.slf4j.Slf4j
@RestController
@RequestMapping("/api/saas/ai-runtime")
@RequiredArgsConstructor
public class AiRuntimeController {
    private static final Set<String> OCR_ROUTES = Set.of("baidu", "aliyun", "volcengine");
    private static final Duration SWITCH_PROBE_TTL = Duration.ofMinutes(10);
    private static final Set<String> OPERATIONS = Set.of(
            "RecognizeEduPaperStructed", "RecognizeEduPaperCut", "RecognizeAdvanced",
            "paper_cut_edu", "doc_analysis", "accurate", "handwriting", "dashscope_vision",
            "route_baidu", "route_aliyun", "route_volcengine", "route_dashscope");
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;

    public record SubjectSwitch(String subject, boolean enabled) {}

    @GetMapping("/subjects")
    public Result<java.util.List<String>> subjects() {
        requirePlatformAdmin();
        return Result.success(subjects.enabled());
    }

    @PutMapping("/subjects")
    public Result<Void> updateSubject(@RequestBody SubjectSwitch change) {
        requirePlatformAdmin();
        subjects.setOpen(change.subject(), change.enabled());
        return Result.success();
    }

    private final JdbcTemplate db;
    private final com.ai.learning.modules.auth.service.PhoneChallenges phones;

    public record SmsSwitch(Boolean enabled) {}

    @GetMapping("/sms")
    public Result<com.ai.learning.modules.auth.service.PhoneChallenges.Mode> sms() {
        requirePlatformAdmin();
        return Result.success(phones.mode());
    }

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

    public record Settings(String paperProvider, String handwritingProvider, String figureMode,
                           Boolean answerMatchAi, Boolean visionFallback, Boolean baiduAnchorFallback,
                           Boolean baiduHandwritingCheck, Long revision, LocalDateTime updatedAt) {}

    @GetMapping
    public Result<Settings> get() {
        requirePlatformAdmin();
        return Result.success(read());
    }

    @PutMapping
    @Transactional
    public Result<Settings> update(@RequestBody Settings settings) {
        long user = requirePlatformAdmin();
        String route = settings.paperProvider();
        if (route == null || !OCR_ROUTES.contains(route) || settings.answerMatchAi() == null
                || settings.revision() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "OCR 链路配置无效");
        }
        Settings current = read();
        if (!current.revision().equals(settings.revision())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "配置已更新，请重新加载后保存");
        }
        if (!route.equals(current.paperProvider())) {
            requireRecentRouteProbe(route);
        }
        int changed = db.update("""
                UPDATE t_ai_runtime_settings SET paper_provider=?, handwriting_provider=?, figure_mode=?,
                    answer_match_ai=?, vision_fallback=FALSE, baidu_anchor_fallback=FALSE, baidu_handwriting_check=FALSE,
                    revision=revision+1, updated_by=?, updated_at=CURRENT_TIMESTAMP
                WHERE id=1 AND revision=?
                """, route, route, route, settings.answerMatchAi(), user, settings.revision());
        if (changed != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "配置已更新，请重新加载后保存");
        }
        return Result.success(read());
    }

    @GetMapping("/prices")
    public Result<JsonNode> prices() {
        requirePlatformAdmin();
        return Result.success(diagnostics("/prices", false));
    }

    public record Probe(String operation, boolean available, Instant checkedAt, Integer elapsedMs, String message) {}

    @GetMapping("/probes")
    public Result<List<Probe>> probes() {
        requirePlatformAdmin();
        return Result.success(db.query("""
                SELECT operation, available, checked_at, elapsed_ms, message
                FROM t_ai_provider_probe ORDER BY operation
                """, (rs, n) -> new Probe(rs.getString(1), rs.getBoolean(2),
                rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(4, Integer.class), rs.getString(5))));
    }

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

    private void requireRecentRouteProbe(String route) {
        LocalDateTime earliest = LocalDateTime.ofInstant(Instant.now().minus(SWITCH_PROBE_TTL), ZoneOffset.UTC);
        Boolean passed = db.query("""
                SELECT available AND checked_at>=? AND checked_at<=? FROM t_ai_provider_probe
                WHERE operation=? FOR UPDATE
                """, rs -> rs.next() && rs.getBoolean(1), earliest,
                LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC), "route_" + route);
        if (!Boolean.TRUE.equals(passed)) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "请先通过目标 OCR 链路测试（有效期 10 分钟）");
        }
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

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Result<?>> handleSettingsError(ResponseStatusException error) {
        int status = error.getStatus().value();
        return ResponseEntity.status(status).body(Result.error(status, error.getReason()));
    }

    private Settings read() {
        return db.queryForObject("""
                SELECT paper_provider, answer_match_ai, revision, updated_at
                FROM t_ai_runtime_settings WHERE id=1
                """, (rs, row) -> {
            String route = switch (rs.getString("paper_provider")) {
                case "aliyun" -> "aliyun";
                case "volcengine" -> "volcengine";
                default -> "baidu";
            };
            return new Settings(route, route, route, rs.getBoolean("answer_match_ai"),
                    false, false, false, rs.getLong("revision"), rs.getObject("updated_at", LocalDateTime.class));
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
