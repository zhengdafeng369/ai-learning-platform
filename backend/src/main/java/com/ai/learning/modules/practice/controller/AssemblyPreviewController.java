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

/**
 * 教师组卷预览与题目审核接口（路由前缀 /api/practice/assembly）。
 *
 * <p>协作对象：AssemblyPreview 负责按槽位（知识点/题型/难度）选题并给出缺失原因，
 * TeacherQuestionReview 负责 AI 生成题的草稿与人工确认。生成题在确认前只是草稿，
 * 不会进入题库；确认动作是唯一把草稿转正并落库的入口，不可绕过。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/practice/assembly")
public class AssemblyPreviewController {
    private final AssemblyPreview assembly;
    private final TeacherQuestionReview review;

    /**
     * 按槽位预览组卷结果（只读，不落库）。
     *
     * <p>request 中的 excludedStems/usedSources 用于避开已用题目，revision 用于前端区分多次预览；
     * 返回项里 origin 标明来源（题库/模板/AI/缺失），issue 说明缺失原因，origin 为 AI 的项需要再走审核确认。</p>
     */
    @PostMapping("/preview")
    public Result<List<AssemblyPreview.Item>> preview(@RequestBody AssemblyPreview.Request request) {
        return Result.success(assembly.preview(request));
    }

    /**
     * 知识点检索，供组卷时选择槽位；query 为空时返回默认候选，subject 为空表示不限学科。
     */
    @GetMapping("/review/knowledge")
    public Result<List<TeacherQuestionReview.Knowledge>> reviewKnowledge(@RequestParam(defaultValue = "") String query, @RequestParam(required = false) String subject) {
        return Result.success(review.search(query, subject));
    }

    /**
     * 读取待确认题目的草稿内容（含答案与解析），供教师核对。
     *
     * @param id 草稿 ID，不存在时返回空结果而非报错
     */
    @GetMapping("/review/{id}")
    public Result<TeacherQuestionReview.Draft> reviewDraft(@PathVariable UUID id) {
        return Result.success(review.draft(id));
    }

    /**
     * 确认或退回 AI 生成题，是草稿转正的唯一入口。
     *
     * <p>副作用：按 command 中的修改内容入库并标记审核结果；重复确认同一草稿会被服务层拒绝，
     * 因此前端失败重试前应先刷新草稿状态。</p>
     */
    @PostMapping("/review/{id}")
    public Result<String> confirmReview(@PathVariable UUID id, @RequestBody TeacherQuestionReview.Confirmation command) {
        return Result.success(review.confirm(id, command));
    }
}
