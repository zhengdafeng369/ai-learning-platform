package com.ai.learning.modules.examActivity.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.examActivity.service.ExamActivityService;
import com.ai.learning.modules.examActivity.entity.ExamActivity;
import com.ai.learning.modules.examActivity.dto.ExamActivityDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/examActivity")
@Tag(name = "考试活动表，代表一次考试或一套试卷的元数据")
public class ExamActivityController extends BaseController {

    private final ExamActivityService  examActivityService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody ExamActivityDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody ExamActivityDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<ExamActivity> detail(Long id){

        return success(
                examActivityService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        examActivityService.removeById(id);

        return success();
    }

}