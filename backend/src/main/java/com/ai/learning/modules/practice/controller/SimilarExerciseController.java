package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.SimilarExercises;
import com.ai.learning.modules.practice.service.SimilarWrittenReview;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 相似题接口（路由前缀 /api/practice/similar）：学生在原题旁做一道同考点练习。
 *
 * <p>只面向学生账号（服务层强制校验 STUDENT 角色），教师/管理员调用会得到业务异常。
 * 相似题可能来自题库、模板或模型生成，其中模型生成会产生外部计费，因此不要在前端做预加载或重复触发。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/practice/similar")
public class SimilarExerciseController {
    private final SimilarExercises exercises;
    private final SimilarWrittenReview writtenReview;

    /** 提交答案的请求体，answer 为纯文本，长度上限 80（服务层校验）。 */
    public record Answer(String answer) {}

    /**
     * 为指定原题的作答生成一道相似题。
     *
     * <p>前置条件：原练习必须已完成批改且该题存在，否则抛业务异常。
     * 副作用：可能写入相似题记录并调用外部模型；返回体含相似题 ID，后续提交答案要用它。</p>
     *
     * @param practiceId 原练习 ID，需当前学生可读
     * @param questionId 原题目 ID
     * @return 题干、提示、题型、选项，以及是否为手写/解答题（written 为 true 时应改走拍照批改）
     */
    @PostMapping("/{practiceId}/{questionId}")
    public Result<SimilarExercises.Prompt> generate(@PathVariable Long practiceId, @PathVariable Long questionId) {
        return Result.success(exercises.generate(practiceId, questionId));
    }

    /**
     * 提交相似题的手写作答照片并批改（仅学生）。
     *
     * <p>这是重操作：会把照片转为 data URI 调视觉模型，批改结果生成一条新的练习记录，
     * 因此同一份作答不要重复提交；返回的 practiceId 即新生成批改记录的 ID。</p>
     *
     * @param id     相似题记录 ID（由 generate 返回）
     * @param photos 手写作答照片，至少一张，格式与尺寸由上传校验决定
     */
    @PostMapping(value = "/{id}/photos", consumes = "multipart/form-data")
    public Result<SimilarWrittenReview.Receipt> grade(@PathVariable UUID id, @RequestParam List<MultipartFile> photos) {
        return Result.success(writtenReview.grade(id, photos));
    }

    /**
     * 提交相似题的书面答案并判定对错（仅学生）。
     *
     * <p>并发语义：服务层对该行加 FOR UPDATE 后写入，重复提交以最后一次落库为准并返回判定结果；
     * 空白答案或超长答案抛业务异常。</p>
     */
    @PutMapping("/{id}/answer")
    public Result<SimilarExercises.Result> submit(@PathVariable UUID id, @RequestBody Answer answer) {
        return Result.success(exercises.submit(id, answer.answer()));
    }
}
