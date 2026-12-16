package com.ai.learning.modules.dashboard;

import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import com.ai.learning.modules.practice.service.PracticeAccess;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据看板与试卷来源网站账号维护接口（{@code /api/dashboard}）。
 * <p>
 * 概览接口按登录身份自动收敛数据范围；试卷来源网站的账号维护仅超级管理员可用，
 * 越权时返回 403（由 {@code requirePlatform} 抛出）。
 */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {
    private final DashboardService dashboard;
    private final PaperSourceAccounts sourceAccounts;
    private final PracticeAccess practiceAccess;

    public record RegistrationUpdate(String status) {}

    /** 列出受支持的试卷来源网站及其注册状态，仅超级管理员可见。 */
    @GetMapping("/paper-source-accounts")
    public Result<List<PaperSourceAccounts.Item>> paperSourceAccounts() {
        requirePlatform();
        return Result.success(sourceAccounts.list());
    }

    /** 更新某来源网站的注册状态，并返回更新后的完整列表。 */
    @PutMapping("/paper-source-accounts/{site}")
    public Result<List<PaperSourceAccounts.Item>> updatePaperSourceAccount(
            @PathVariable String site, @RequestBody RegistrationUpdate command) {
        var actor = requirePlatform();
        sourceAccounts.save(site, command.status(), actor.user());
        return Result.success(sourceAccounts.list());
    }

    private PracticeAccess.Account requirePlatform() {
        var actor = practiceAccess.current();
        if (!actor.platform()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅超级管理员可管理试卷来源网站");
        return actor;
    }

    /**
     * 看板概览。
     *
     * @param days 统计区间，取值 7 或 30，默认 7
     * @return 概览数据
     */
    @GetMapping
    public Result<DashboardService.Overview> overview(@RequestParam(defaultValue = "7") int days) {
        return Result.success(dashboard.overview(days));
    }
}
