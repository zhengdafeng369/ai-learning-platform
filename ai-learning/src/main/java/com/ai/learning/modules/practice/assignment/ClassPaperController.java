package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/practice/assignments")
@RequiredArgsConstructor
public class ClassPaperController {
    private final ClassPaperAssignments papers;

    @GetMapping("/report")
    public Result<List<ClassPaperAssignments.ClassReport>> report(@RequestParam(required = false) String className) {
        return Result.success(papers.reports(className));
    }

    @GetMapping("/teacher")
    public Result<List<ClassPaperAssignments.Summary>> teacher() { return Result.success(papers.teacherPapers()); }

    @GetMapping("/classes")
    public Result<List<ClassPaperAssignments.ClassOption>> classes() { return Result.success(papers.classes()); }

    @GetMapping("/mine")
    public Result<List<ClassPaperAssignments.Summary>> mine() { return Result.success(papers.studentPapers()); }

    @GetMapping("/{id}/draft")
    public Result<ClassPaperAssignments.Draft> draft(@PathVariable long id) { return Result.success(papers.draft(id)); }

    @PostMapping("/draft")
    public Result<String> create(@RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(null, draft));
    }

    @PutMapping("/{id}/draft")
    public Result<String> save(@PathVariable long id, @RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(id, draft));
    }

    @PostMapping("/{id}/publish")
    public Result<String> publish(@PathVariable long id, @RequestParam long classId) {
        papers.publish(id, classId);
        return Result.success("已发布");
    }

    @GetMapping("/{id}/submissions")
    public Result<List<ClassPaperAssignments.Submission>> submissions(@PathVariable long id) {
        return Result.success(papers.submissions(id));
    }

    @GetMapping("/{id}/questions")
    public Result<List<ClassPaperAssignments.Question>> questions(@PathVariable long id) {
        return Result.success(papers.studentQuestions(id));
    }
}
