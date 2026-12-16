package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.ReportPdfRenderer;
import com.ai.learning.modules.practice.service.ReportShareAccess;
import com.ai.learning.modules.practice.service.WeeklyStudyReport;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import com.ai.learning.modules.practice.entity.ReportAccessCode;
import com.ai.learning.modules.practice.mapper.ReportAccessCodeMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

/**
 * 家长报告只读分享：教师签发短期链接，家长免登录查看同一份报告，
 * 并可下载服务端渲染的 PDF。分享内容由 Token 内的学生与周期决定，
 * 不接受链接侧的越权参数。
 *
 * <p>安全约束：链接有效期 1–90 天（默认 7 天），学生与租户全部从 Token 解析，查询参数不可覆盖；
 * 6 位访问码是弱凭据，因此按来源地址限流（每分钟 20 次）并配合 ReportShareAccess 的失败计数与冷却，
 * 命中限流返回 429。报告数据统一走 WeeklyStudyReport，PDF 与网页同源同口径，
 * 不要在 PDF 分支里单独计算统计。</p>
 */
@RestController
@RequiredArgsConstructor
public class ReportShareController {

    private final JwtUtil jwt;
    private final WeeklyStudyReport reports;
    private final PracticeAccess access;
    private final ReportPdfRenderer pdfRenderer;
    private final ReportAccessCodeMapper accessCodes;
    private final ReportShareAccess credentials;

    private static final SecureRandom CODE_RANDOM = new SecureRandom();

    /**
     * 签发只读分享链接。仅能为本机构可读的学生生成。
     */
    @PostMapping("/api/practice/report-share")
    public Result<Map<String, Object>> share(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
            @RequestParam(required = false) String subject,
            @RequestParam(defaultValue = "week") String period,
            @RequestParam(defaultValue = "7") int days) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        int span = Math.max(1, Math.min(days, 90));
        String token = jwt.createReportShareToken(target, access.studentTenant(account, target), period,
                week == null ? null : week.toString(), subject, span);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("token", token);
        payload.put("path", "/report/share?token=" + token);
        payload.put("expireDays", span);
        return Result.success(payload);
    }

    /**
     * 家长免登录读取分享报告。Token 过期或被篡改时统一提示重新生成。
     */
    @GetMapping("/api/public/report/{token}")
    public Result<Map<String, Object>> read(@PathVariable String token) {
        try {
            ShareTarget target = resolve(token);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("studentName", target.name);
            payload.put("period", target.period);
            payload.put("report", reports.report(target.tenant, target.student, target.week, target.subject, target.period));
            return Result.success(payload);
        } catch (Exception error) {
            return Result.fail("链接已失效，请让老师重新生成");
        }
    }

    /**
     * 下载服务端渲染的 PDF 报告，与分享页同源同权限。
     */
    @GetMapping("/api/public/report/{token}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable String token) {
        try {
            ShareTarget target = resolve(token);
            var report = reports.report(target.tenant, target.student, target.week, target.subject, target.period);
            byte[] pdf = pdfRenderer.render(html(target, report), null);
            String filename = URLEncoder.encode("学习报告-" + target.name + ".pdf", StandardCharsets.UTF_8)
                    .replace("+", "%20");
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=report.pdf; filename*=UTF-8''" + filename)
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdf);
        } catch (Exception error) {
            return ResponseEntity.status(410).build();
        }
    }

    /**
     * 教师生成或查看学生访问码。默认返回现有有效码，reset=true 时停用旧码并新建。
     */
    @PostMapping("/api/practice/report-code")
    public Result<Map<String, Object>> createCode(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String subject,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(defaultValue = "false") boolean reset) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        ReportAccessCode existing = accessCodes.selectOne(new LambdaQueryWrapper<ReportAccessCode>()
                .eq(ReportAccessCode::getStudentId, target)
                .eq(ReportAccessCode::getStatus, 1)
                .orderByDesc(ReportAccessCode::getId)
                .last("LIMIT 1"));
        if (existing != null && !reset) {
            return Result.success(codePayload(existing));
        }
        if (existing != null) {
            existing.setStatus(0);
            accessCodes.updateById(existing);
        }
        ReportAccessCode created = new ReportAccessCode();
        created.setCode(newCode());
        created.setStudentId(target);
        created.setTenantId(access.studentTenant(account, target));
        created.setPeriod(period);
        created.setSubject(subject);
        created.setStatus(1);
        accessCodes.insert(created);
        return Result.success(codePayload(created));
    }

    /**
     * 家长凭六位访问码免登录查看报告。访问码与长链接共享同一份报告数据。
     */
    @GetMapping("/api/public/report/code/{code}")
    public Result<Map<String, Object>> readByCode(@PathVariable String code, HttpServletRequest request) {
        if (!allowAttempt(request)) {
            return Result.fail("尝试次数过多，请稍后再试");
        }
        ReportShareAccess.Share share = credentials.byCode(code);
        if (share == null) {
            return Result.fail("访问码无效或已停用");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("studentName", share.name());
        payload.put("period", share.period());
        payload.put("report", reports.report(share.tenant(), share.student(), null,
                share.subject(), share.period()));
        return Result.success(payload);
    }

    /**
     * 下载访问码对应的 PDF，与页面数据一致。
     */
    @GetMapping("/api/public/report/code/{code}/pdf")
    public ResponseEntity<byte[]> pdfByCode(@PathVariable String code, HttpServletRequest request) {
        if (!allowAttempt(request)) {
            return ResponseEntity.status(429).build();
        }
        ReportShareAccess.Share share = credentials.byCode(code);
        if (share == null) {
            return ResponseEntity.status(404).build();
        }
        ShareTarget target = new ShareTarget(share.student(), share.tenant(), share.period(),
                share.week(), share.subject(), share.name());
        byte[] pdf = pdfRenderer.render(html(target,
                reports.report(share.tenant(), share.student(), null,
                        share.subject(), share.period())), null);
        String filename = URLEncoder.encode("学习报告-" + target.name + ".pdf", StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=report.pdf; filename*=UTF-8''" + filename)
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    private Map<String, Object> codePayload(ReportAccessCode record) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", record.getCode());
        payload.put("studentId", record.getStudentId());
        payload.put("period", record.getPeriod());
        payload.put("subject", record.getSubject());
        return payload;
    }

    /**
     * 生成一个未被占用的 6 位数字访问码，最多重试 12 次，全部冲突则抛 IllegalStateException。
     * 并发下仍可能撞码，唯一性最终依赖库表约束与调用方的插入重试。
     */
    private String newCode() {
        for (int i = 0; i < 12; i++) {
            String candidate = String.format("%06d", CODE_RANDOM.nextInt(1_000_000));
            Long used = accessCodes.selectCount(new LambdaQueryWrapper<ReportAccessCode>()
                    .eq(ReportAccessCode::getCode, candidate));
            if (used == null || used == 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("访问码生成失败，请重试");
    }

    /** 访问码试错限流：按来源地址每分钟最多 20 次，避免枚举六位码。 */
    private boolean allowAttempt(HttpServletRequest request) {
        String ip = request == null ? "unknown" : String.valueOf(request.getRemoteAddr());
        return credentials.allow("code", ip, 20);
    }

    private ShareTarget resolve(String token) {
        ReportShareAccess.Share share = credentials.byToken(token);
        return new ShareTarget(share.student(), share.tenant(), share.period(), share.week(),
                share.subject(), share.name());
    }

    private record ShareTarget(Long student, Long tenant, String period, LocalDate week, String subject, String name) {}

    /**
     * 生成 PDF 用的 HTML 片段：A4 版式，内容与网页报告同口径（正确率 = 正确题数 / (已批改 + 未作答)），
     * 只挑最重要的三处薄弱点展开。所有外部文本都经 {@link #escape(String)} 转义，
     * 新增拼接内容时必须同样转义，否则会引入 HTML 注入。
     */
    private String html(ShareTarget target, WeeklyStudyReport.Report report) {
        String periodName = switch (target.period) {
            case "month" -> "月报";
            case "quarter" -> "季度报告";
            default -> "周报";
        };
        StringBuilder body = new StringBuilder(4096);
        body.append("<html><head><meta charset=\"utf-8\"/><style>")
                .append("@page { size: A4; margin: 16mm 14mm; }")
                .append("body { font-family: ReportCJK, sans-serif; color: #1f2937; font-size: 12px; line-height: 1.7; }")
                .append("h1 { font-size: 20px; color: #184857; margin: 0 0 4px; }")
                .append("h2 { font-size: 14px; color: #184857; margin: 18px 0 8px; border-left: 4px solid #4b8f88; padding-left: 8px; }")
                .append(".meta { color: #52616b; font-size: 11px; margin-bottom: 12px; }")
                .append(".summary { background: #edf5f7; padding: 10px 12px; border-radius: 6px; }")
                .append("table { width: 100%; border-collapse: collapse; margin-top: 6px; }")
                .append("th, td { border-bottom: 1px solid #e2e8f0; padding: 6px 8px; text-align: left; font-size: 11px; }")
                .append("th { color: #52616b; font-weight: normal; background: #f6f8fb; }")
                .append("ol, ul { margin: 6px 0 0 18px; padding: 0; }")
                .append("li { margin: 3px 0; }")
                .append(".note { margin-top: 16px; color: #52616b; font-size: 10px; border-top: 1px solid #dbe4e8; padding-top: 8px; }")
                .append("</style></head><body>");

        body.append("<h1>").append(escape(target.name)).append(" · 学习").append(periodName).append("</h1>");
        body.append("<div class=\"meta\">").append(report.current().from()).append(" 至 ")
                .append(report.current().to()).append("　数据截至 ")
                .append(report.latestAnswerDate() == null ? report.current().to() : report.latestAnswerDate())
                .append("</div>");

        int assessed = report.current().graded() + report.current().blank();
        int rate = assessed == 0 ? 0 : Math.round(report.current().correct() * 100f / assessed);
        body.append("<div class=\"summary\">本期完成 ").append(report.current().papers())
                .append(" 次练习，共 ").append(assessed).append(" 道题纳入结果分析，题目正确率为 ")
                .append(rate).append("%。</div>");

        body.append("<h2>本期概况</h2><table><tr><th>批改记录</th><th>有逐题结果的试卷</th><th>已批改题数</th><th>有效题正确率</th></tr><tr>")
                .append("<td>").append(report.current().papers()).append("</td>")
                .append("<td>").append(report.current().papersWithResults()).append("</td>")
                .append("<td>").append(report.current().graded()).append("</td>")
                .append("<td>").append(rate).append("%</td></tr></table>");

        var baseline = report.baseline();
        if (baseline != null) {
            body.append("<h2>基线对比</h2><table><tr><th>本期</th><th>上期</th><th>班均</th><th>目标</th></tr><tr>")
                    .append("<td>").append(percent(baseline.currentRate())).append("</td>")
                    .append("<td>").append(percent(baseline.previousRate())).append("</td>")
                    .append("<td>").append(baseline.hasClassData()
                            ? percent(baseline.classRate()) + "（" + baseline.classSize() + " 人）" : "—（样本不足）").append("</td>")
                    .append("<td>").append(percent(baseline.targetRate())).append("</td></tr></table>");
            String conclusion = baselineConclusion(baseline);
            if (!conclusion.isBlank()) body.append("<div class=\"summary\">").append(escape(conclusion)).append("</div>");
        }

        List<WeeklyStudyReport.SubjectResult> subjects = report.subjectResults().stream()
                .filter(row -> row.graded() + row.blank() > 0).toList();
        if (!subjects.isEmpty()) {
            body.append("<h2>各学科表现</h2><table><tr><th>学科</th><th>正确率</th><th>题量</th></tr>");
            for (var row : subjects) {
                int total = row.graded() + row.blank();
                body.append("<tr><td>").append(escape(subjectName(row.subject()))).append("</td><td>")
                        .append(total == 0 ? "—" : Math.round(row.correct() * 100f / total) + "%")
                        .append("</td><td>").append(row.correct()).append("/").append(total).append(" 题</td></tr>");
            }
            body.append("</table>");
        }

        List<WeeklyStudyReport.ComplexityResult> levels = report.difficultyResults().stream()
                .filter(row -> row.level() >= 1 && row.level() <= 3 && row.graded() + row.blank() > 0).toList();
        if (!levels.isEmpty()) {
            body.append("<h2>题目难度表现</h2><table><tr><th>难度</th><th>正确率</th><th>题量</th></tr>");
            for (var row : levels) {
                int total = row.graded() + row.blank();
                body.append("<tr><td>").append(levelName(row.level())).append("</td><td>")
                        .append(Math.round(row.correct() * 100f / total)).append("%</td><td>")
                        .append(row.correct()).append("/").append(total).append(" 题</td></tr>");
            }
            body.append("</table>");
        }

        List<WeeklyStudyReport.Cause> causes = report.causes().stream()
                .filter(cause -> cause.current() > 0).limit(5).toList();
        if (!causes.isEmpty()) {
            body.append("<h2>主要错因</h2><table><tr><th>错因</th><th>本期</th><th>上期</th></tr>");
            for (var cause : causes) {
                body.append("<tr><td>").append(escape(cause.name())).append("</td><td>")
                        .append(cause.current()).append("</td><td>").append(cause.previous()).append("</td></tr>");
            }
            body.append("</table>");
        }

        List<WeeklyStudyReport.MasteryPoint> weak = report.masteryPoints().stream()
                .filter(point -> List.of("未掌握", "待巩固", "遗忘").contains(point.status()))
                .sorted((a, b) -> a.rate() != b.rate() ? Integer.compare(a.rate(), b.rate())
                        : Integer.compare(b.sampleCount(), a.sampleCount()))
                .limit(3).toList();
        if (!weak.isEmpty()) {
            body.append("<h2>当前最需要关注的三个问题</h2><ul>");
            for (var point : weak) {
                body.append("<li>").append(escape(point.name())).append("（")
                        .append(escape(subjectName(point.subject()))).append("）近期正确率 ")
                        .append(point.rate()).append("%（").append(point.recentCorrect()).append("/")
                        .append(point.recentCount()).append("），主要表现为")
                        .append(escape(point.lastCause() == null || point.lastCause().isBlank() ? "需要继续观察" : point.lastCause()))
                        .append("。</li>");
            }
            body.append("</ul>");
        }

        body.append("<h2>家长可以这样配合</h2><ol>");
        body.append("<li>先让孩子说出错在哪里，再查看标准答案，不直接代替完成。</li>");
        for (var point : weak.subList(0, Math.min(2, weak.size()))) {
            body.append("<li>围绕「").append(escape(point.name())).append("」，本周陪孩子复做 2 道同类题，并让孩子口述关键步骤。</li>");
        }
        body.append("<li>每次复习后记录是否能独立完成关键步骤。</li></ol>");

        body.append("<div class=\"note\">报告只使用已完成批改的题目。未作答会计入结果，作答证据不足的题目单独标记，不直接作为孩子能力判断。生成于 ")
                .append(LocalDate.now()).append("。</div>");
        body.append("</body></html>");
        return body.toString();
    }

    /** 与网页端同一句基线结论，保证 PDF 与页面一致。 */
    private static String baselineConclusion(WeeklyStudyReport.Baseline baseline) {
        if (baseline.currentRate() == null) return "";
        String target = baseline.targetRate() <= baseline.currentRate()
                ? "已达到阶段目标" : "距目标还差 " + (baseline.targetRate() - baseline.currentRate()) + "pt";
        if (!baseline.hasClassData() || baseline.classRate() == null) return target;
        int gap = baseline.currentRate() - baseline.classRate();
        if (gap > 0) return "高于班均 " + gap + "pt，" + target;
        if (gap < 0) return "低于班均 " + (-gap) + "pt，建议先看下方重点问题";
        return "与班均持平，" + target;
    }

    private static String percent(Integer value) {
        return value == null ? "—" : value + "%";
    }

    private static String levelName(int level) {
        return switch (level) {
            case 1 -> "简单题";
            case 2 -> "中等题";
            case 3 -> "困难题";
            default -> "未标注";
        };
    }

    private static String subjectName(String code) {
        return ReportShareAccess.subjectName(code);
    }

    private static String escape(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
