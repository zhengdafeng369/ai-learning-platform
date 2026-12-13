package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/independent-teacher-invites")
@RequiredArgsConstructor
public class IndependentTeacherInviteController {
    private final IndependentTeacherInvites invitations;
    private final BillingService billing;
    private final com.ai.learning.modules.auth.service.AuthLimits limits;

    public record Invitation(String code, String teacherId) {}

    @GetMapping("/roster")
    public Result<IndependentTeacherInvites.Overview> roster() { return Result.success(invitations.overview()); }

    @PostMapping("/roster")
    public Result<String> create() {
        throttle();
        return Result.success(invitations.renewCode());
    }

    @GetMapping("/teachers")
    public Result<List<IndependentTeacherInvites.Member>> teachers() { return Result.success(invitations.teachers()); }

    @PostMapping("/preview")
    public Result<IndependentTeacherInvites.Member> preview(@RequestBody Invitation invitation) {
        throttle();
        return Result.success(invitations.preview(invitation.code()));
    }

    @PostMapping("/join")
    public Result<Void> join(@RequestBody Invitation invitation) {
        throttle();
        invitations.join(invitation.code(), invitation.teacherId());
        return Result.success();
    }

    @DeleteMapping("/roster")
    public Result<Void> removeStudent(@RequestParam long studentId) {
        throttle();
        invitations.removeStudent(studentId);
        return Result.success();
    }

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
