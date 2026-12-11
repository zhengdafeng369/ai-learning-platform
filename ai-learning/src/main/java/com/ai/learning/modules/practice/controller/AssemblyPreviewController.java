package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.AssemblyPreview;
import com.ai.learning.modules.practice.service.TeacherQuestionReview;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/practice/assembly")
public class AssemblyPreviewController {
    private final AssemblyPreview assembly;
    private final TeacherQuestionReview review;

    @PostMapping("/preview")
    public Result<List<AssemblyPreview.Item>> preview(@RequestBody AssemblyPreview.Request request) {
        return Result.success(assembly.preview(request));
    }
    @GetMapping("/review/knowledge")
    public Result<List<TeacherQuestionReview.Knowledge>> reviewKnowledge(@RequestParam(defaultValue = "") String query, @RequestParam(required = false) String subject) {
        return Result.success(review.search(query, subject));
    }

    @GetMapping("/review/{id}")
    public Result<TeacherQuestionReview.Draft> reviewDraft(@PathVariable UUID id) {
        return Result.success(review.draft(id));
    }

    @PostMapping("/review/{id}")
    public Result<String> confirmReview(@PathVariable UUID id, @RequestBody TeacherQuestionReview.Confirmation command) {
        return Result.success(review.confirm(id, command));
    }
}
