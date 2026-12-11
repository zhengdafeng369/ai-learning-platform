package com.ai.learning.modules.exercisePaper.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.exercisePaper.service.ExercisePaperService;
import com.ai.learning.modules.exercisePaper.entity.ExercisePaper;
import com.ai.learning.modules.exercisePaper.dto.ExercisePaperDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/exercisePaper")
@Tag(name = "系统生成的练习题或测试卷，可针对学生薄弱点自动出题")
public class ExercisePaperController extends BaseController {

    private final ExercisePaperService  exercisePaperService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody ExercisePaperDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody ExercisePaperDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<ExercisePaper> detail(Long id){

        return success(
                exercisePaperService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        exercisePaperService.removeById(id);

        return success();
    }

}