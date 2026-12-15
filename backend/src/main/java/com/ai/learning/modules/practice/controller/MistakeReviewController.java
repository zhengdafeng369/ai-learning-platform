package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.MistakeReviewService;
import com.ai.learning.modules.practice.service.PracticeAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 错题集复习状态机接口。权限写法与 PracticeController#mistakes 完全一致：
 * 超级管理员查看全平台、机构管理员查看本机构、教师与学生按各自数据权限。
 */
@RestController
@RequestMapping("/api/practice/mistakes")
@RequiredArgsConstructor
public class MistakeReviewController extends BaseController {

    private final PracticeAccess access;
    private final MistakeReviewService reviews;

    /**
     * 错题集列表：在既有派生错题上合并复习状态。历史错题没有状态记录时按待巩固返回。
     */
    @GetMapping("/board")
    public Result<MistakeReviewService.Board> board(@RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize) {
        var account = access.current();
        boolean platformOverview = studentId == null && account.platform();
        boolean wholeInstitution = studentId == null && account.institutionAdmin();
        Long target = platformOverview || wholeInstitution ? null : studentId == null ? account.user() : studentId;
        if (!platformOverview && !wholeInstitution && !access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        return success(reviews.board(platformOverview ? null : access.studentTenant(account, target), target,
                platformOverview, Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)), state));
    }

    /**
     * 提交一次复习结果：服务端写事件流水、更新最近复习时间并重算状态。
     */
    @PostMapping("/review")
    public Result<MistakeReviewService.ReviewResult> review(
            @RequestBody MistakeReviewService.ReviewRequest request) {
        return success(reviews.review(access.current(), request));
    }

    /**
     * 该 ISO 周的复习安排：W1 早/中/晚、W2 每天一次、W3 周一与周三、W4 验收，
     * 周内含月末最后一天时额外返回月末回归。
     */
    @GetMapping("/plan")
    public Result<MistakeReviewService.Plan> plan(@RequestParam(required = false) Long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        return success(reviews.plan(access.studentTenant(account, target), target, week));
    }

    /** 自然月统计：当月新收集、当月转修正、当月复发与当月进入休眠。 */
    @GetMapping("/stats")
    public Result<MistakeReviewService.Stats> stats(@RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String month) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        return success(reviews.stats(access.studentTenant(account, target), target, month));
    }

    /** 期末重点清单：未修正优先、复发次数降序、首次答错时间升序，最多 100 条。 */
    @GetMapping("/final-review")
    public Result<MistakeReviewService.FinalReview> finalReview(@RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String term) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) {
            return Result.fail("无权查看该学生");
        }
        return success(reviews.finalReview(access.studentTenant(account, target), target, term));
    }
}
