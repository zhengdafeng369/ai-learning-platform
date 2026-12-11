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