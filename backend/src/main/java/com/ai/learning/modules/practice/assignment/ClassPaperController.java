package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 班级试卷/作业接口（路由前缀 /api/practice/assignments）。
 *
 * <p>教师端：保存与发布组卷草稿、查看交卷名单、查看班级报告；学生端：查看自己收到的试卷。
 * 角色与租户校验全部在 ClassPaperAssignments 内完成（按 TenantContext 判定），
 * 本类只做参数转发，因此不要在这里放宽或绕过那些校验。所有写操作成功与否都用业务异常表达。</p>
 */
@RestController
@RequestMapping("/api/practice/assignments")
@RequiredArgsConstructor
public class ClassPaperController {
    private final ClassPaperAssignments papers;

    /**
     * 班级作业统计报告，仅平台账号与机构管理员可调用；className 为班级名关键字，可空。
     */
    @GetMapping("/report")
    public Result<List<ClassPaperAssignments.ClassReport>> report(@RequestParam(required = false) String className) {
        return Result.success(papers.reports(className));
    }

    /** 教师自己创建的作业列表（含未发布草稿）。 */
    @GetMapping("/teacher")
    public Result<List<ClassPaperAssignments.Summary>> teacher() { return Result.success(papers.teacherPapers()); }

    /** 当前教师可发布的班级下拉项。 */
    @GetMapping("/classes")
    public Result<List<ClassPaperAssignments.ClassOption>> classes() { return Result.success(papers.classes()); }

    /** 学生端：自己收到的已发布作业与交卷状态。 */
    @GetMapping("/mine")
    public Result<List<ClassPaperAssignments.Summary>> mine() { return Result.success(papers.studentPapers()); }

    /** 读取未发布草稿内容，已发布或非本人创建会抛业务异常。 */
    @GetMapping("/{id}/draft")
    public Result<ClassPaperAssignments.Draft> draft(@PathVariable long id) { return Result.success(papers.draft(id)); }

    /** 新建草稿并返回作业 ID。 */
    @PostMapping("/draft")
    public Result<String> create(@RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(null, draft));
    }

    /** 覆盖保存已有草稿，仅未发布状态可改。 */
    @PutMapping("/{id}/draft")
    public Result<String> save(@PathVariable long id, @RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(id, draft));
    }

    /**
     * 把草稿发布到指定班级并生成学生名单（事务内完成）。
     * 班级必须是本人在教班级、题位必须完整、班级必须有在读学生，否则抛业务异常且不产生任何名单。
     */
    @PostMapping("/{id}/publish")
    public Result<String> publish(@PathVariable long id, @RequestParam long classId) {
        papers.publish(id, classId);
        return Result.success("已发布");
    }

    /** 教师查看某份作业的交卷名单。 */
    @GetMapping("/{id}/submissions")
    public Result<List<ClassPaperAssignments.Submission>> submissions(@PathVariable long id) {
        return Result.success(papers.submissions(id));
    }

    /** 学生查看作业题目（已裁剪答案与过程信息）。 */
    @GetMapping("/{id}/questions")
    public Result<List<ClassPaperAssignments.Question>> questions(@PathVariable long id) {
        return Result.success(papers.studentQuestions(id));
    }
}
