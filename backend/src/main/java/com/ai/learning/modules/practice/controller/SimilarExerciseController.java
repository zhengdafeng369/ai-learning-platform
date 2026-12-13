package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.SimilarExercises;
import com.ai.learning.modules.practice.service.SimilarWrittenReview;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/practice/similar")
public class SimilarExerciseController {
    private final SimilarExercises exercises;
    private final SimilarWrittenReview writtenReview;

    public record Answer(String answer) {}

    @PostMapping("/{practiceId}/{questionId}")
    public Result<SimilarExercises.Prompt> generate(@PathVariable Long practiceId, @PathVariable Long questionId) {
        return Result.success(exercises.generate(practiceId, questionId));
    }

    @PostMapping(value = "/{id}/photos", consumes = "multipart/form-data")
    public Result<SimilarWrittenReview.Receipt> grade(@PathVariable UUID id, @RequestParam List<MultipartFile> photos) {
        return Result.success(writtenReview.grade(id, photos));
    }

    @PutMapping("/{id}/answer")
    public Result<SimilarExercises.Result> submit(@PathVariable UUID id, @RequestBody Answer answer) {
        return Result.success(exercises.submit(id, answer.answer()));
    }
}
