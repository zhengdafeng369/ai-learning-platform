package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 独立教师邀请码接口，路由前缀 {@code /api/independent-teacher-invites}。
 *
 * <p>除查询名册与教师列表外，其余写操作与预览都受限流保护（同一用户 10 分钟内
 * 最多 20 次），防止邀请码被暴力枚举；身份校验与业务规则在
 * {@link IndependentTeacherInvites} 内完成。</p>
 */
@RestController
@RequestMapping("/api/independent-teacher-invites")
@RequiredArgsConstructor
public class IndependentTeacherInviteController {
    private final IndependentTeacherInvites invitations;
    private final BillingService billing;
    private final com.ai.learning.modules.auth.service.AuthLimits limits;

    /** 加入/预览邀请码的请求体；{@code teacherId} 仅加入时需要，用于校验邀请码未被更换。 */
    public record Invitation(String code, String teacherId) {}

    /** 独立教师查看自己的邀请码与名册。 */
    @GetMapping("/roster")
    public Result<IndependentTeacherInvites.Overview> roster() { return Result.success(invitations.overview()); }

    /** 重新生成邀请码，旧码立即失效；写操作受限流保护。 */
    @PostMapping("/roster")
    public Result<String> create() {
        throttle();
        return Result.success(invitations.renewCode());
    }

    /** 独立学生查看自己已加入的教师名册。 */
    @GetMapping("/teachers")
    public Result<List<IndependentTeacherInvites.Member>> teachers() { return Result.success(invitations.teachers()); }

    /** 学生预览邀请码对应的教师信息，不限流则可能被用于穷举邀请码，故同样受限流保护。 */
    @PostMapping("/preview")
    public Result<IndependentTeacherInvites.Member> preview(@RequestBody Invitation invitation) {
        throttle();
        return Result.success(invitations.preview(invitation.code()));
    }

    /** 学生凭邀请码加入教师名册，重复提交幂等。 */
    @PostMapping("/join")
    public Result<Void> join(@RequestBody Invitation invitation) {
        throttle();
        invitations.join(invitation.code(), invitation.teacherId());
        return Result.success();
    }

    /** 独立教师把学生移出自己的名册。 */
    @DeleteMapping("/roster")
    public Result<Void> removeStudent(@RequestParam long studentId) {
        throttle();
        invitations.removeStudent(studentId);
        return Result.success();
    }

    /** 独立学生退出指定教师的名册。 */
    @DeleteMapping("/teachers")
    public Result<Void> leaveTeacher(@RequestParam long teacherId) {
        throttle();
        invitations.leaveTeacher(teacherId);
        return Result.success();
    }

    private void throttle() {
        limits.check("independent-teacher-invite", billing.currentUser().toString(), 20, 600);
    }
}
