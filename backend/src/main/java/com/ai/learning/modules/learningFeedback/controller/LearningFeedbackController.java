package com.ai.learning.modules.learningFeedback.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.learningFeedback.service.LearningFeedbackService;
import com.ai.learning.modules.learningFeedback.entity.LearningFeedback;
import com.ai.learning.modules.learningFeedback.dto.LearningFeedbackDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 学习反馈建议接口（{@code /learningFeedback}）。
 * <p>
 * 注意路径没有 {@code /api} 前缀。{@code add}、{@code update} 目前是占位实现：只校验入参并返回成功，
 * 不写库；补齐时需要保证同一学生同一反馈类型不重复推送（幂等），并依赖 {@code BaseEntity.tenantId} 做租户隔离。
 * <p>
 * 数据口径：{@code feedbackType} 区分「知识点薄弱提醒」与「错题练习推荐」，{@code readStatus} 为已读标记，
 * 删除走逻辑删除以保留历史推送记录。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/learningFeedback")
@Tag(name = "学习反馈建议")
public class LearningFeedbackController extends BaseController {

    private final LearningFeedbackService  learningFeedbackService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody LearningFeedbackDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody LearningFeedbackDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<LearningFeedback> detail(Long id){

        return success(
                learningFeedbackService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        learningFeedbackService.removeById(id);

        return success();
    }

}