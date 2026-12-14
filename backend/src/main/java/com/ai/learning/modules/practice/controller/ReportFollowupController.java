package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.auth.service.AuthLimits;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.ReportFollowupService;
import com.ai.learning.modules.practice.service.ReportShareAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDate;

/**
 * 家长报告回执：家长用访问码或分享链接免登录标记已读、写下家庭约定并回顾结果。
 * 学生归属一律由凭据解析，客户端不能指定；教师端只读同一份回执行。
 */
@RestController
@RequiredArgsConstructor
public class ReportFollowupController {

    /** 读接口每 IP 每分钟 20 次，写接口 10 次。 */
    private static final int READ_LIMIT = 20;
    private static final int WRITE_LIMIT = 10;
    /** 凭据无效统一提示，不区分具体原因。 */
    private static final String CREDENTIAL_INVALID = "凭证无效或已失效，请让老师重新生成";

    private final ReportFollowupService service;
    private final ReportShareAccess credentials;
    private final PracticeAccess access;

    public record FollowupRequest(String kind, String credential, String event, String text, String result) {}

    /**
     * 写入一条回执。event=view 记录已读（同一周期同一天只计一次），
     * event=action 覆盖家庭约定，event=review 覆盖回顾结果。
     */
    @PostMapping("/api/public/report/followup")
    public Result<ReportFollowupService.State> submit(@RequestBody(required = false) FollowupRequest body,
                                                      HttpServletRequest request) {
        String ip = ip(request);
        guard("followup-write", ip, WRITE_LIMIT);
        ReportFollowupService.Target target = resolve(body == null ? null : body.kind(),
                body == null ? null : body.credential(), ip);
        if (target == null) return Result.fail(CREDENTIAL_INVALID);
        return Result.success(service.record(target, body.event(), body.text(), body.result(),
                ReportFollowupService.ipHash(ip)));
    }

    /** 读取当前报告的回执状态。 */
    @GetMapping("/api/public/report/followup")
    public Result<ReportFollowupService.State> state(@RequestParam(required = false) String kind,
                                                      @RequestParam(required = false) String credential,
                                                      HttpServletRequest request) {
        String ip = ip(request);
        guard("followup-read", ip, READ_LIMIT);
        ReportFollowupService.Target target = resolve(kind, credential, ip);
        if (target == null) return Result.fail(CREDENTIAL_INVALID);
        return Result.success(service.state(target));
    }

    /** 读取该生近 N 条回执，默认 8 条、最多 20 条。 */
    @GetMapping("/api/public/report/followup/history")
    public Result<ReportFollowupService.History> history(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String credential,
            @RequestParam(defaultValue = "8") int limit,
            @RequestParam(required = false) String subject,
            HttpServletRequest request) {
        String ip = ip(request);
        guard("followup-read", ip, READ_LIMIT);
        ReportFollowupService.Target target = resolve(kind, credential, ip);
        if (target == null) return Result.fail(CREDENTIAL_INVALID);
        return Result.success(service.history(target, limit, subject));
    }

    /** 教师端查看同一份回执，沿用学情报告的「能否查看该学生」鉴权。 */
    @GetMapping("/api/practice/report-followup")
    public Result<ReportFollowupService.State> teacherState(
            @RequestParam(required = false) Long studentId,
            @RequestParam(defaultValue = "week") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
            @RequestParam(required = false) String subject) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        Long tenant = access.studentTenant(account, target);
        return Result.success(service.state(service.target(tenant, target, period, week, subject, null)));
    }

    /** 限流与冷却：按来源地址区分接口桶，超出额度返回 429。 */
    private void guard(String bucket, String ip, int limit) {
        if (credentials.cooling(ip) || !credentials.allow(bucket, ip, limit)) {
            throw new AuthLimits.LimitExceeded();
        }
    }

    /** 解析凭据得到回执归属，失败按同一提示返回并累计失败次数。 */
    private ReportFollowupService.Target resolve(String kind, String credential, String ip) {
        try {
            ReportShareAccess.Share share = "token".equals(kind)
                    ? credentials.byToken(credential)
                    : credentials.byCode(credential);
            if (share == null) throw new IllegalArgumentException("credential not found");
            credentials.passed(ip);
            return service.target(share);
        } catch (RuntimeException error) {
            credentials.failed(ip);
            return null;
        }
    }

    private static String ip(HttpServletRequest request) {
        return request == null ? "unknown" : String.valueOf(request.getRemoteAddr());
    }
}
