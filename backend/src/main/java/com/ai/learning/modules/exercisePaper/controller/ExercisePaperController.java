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

/**
 * 练习卷（自动组出的练习/测试卷）维护接口，路由前缀 /exercisePaper。
 *
 * <p>现状：add/update 为占位实现，校验参数后直接返回成功，不落库；真正的练习卷生成由组卷服务完成。
 * detail/delete 走 MyBatis-Plus 通用方法，受租户拦截器与逻辑删除约束，跨租户 ID 查不到数据。</p>
 */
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