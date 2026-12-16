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

/**
 * 考试活动接口（{@code /examActivity}），一次考试或一套试卷的元数据入口。
 * <p>
 * 注意路径没有 {@code /api} 前缀，且整体在安全配置中被限制为超级管理员访问。
 * {@code add}、{@code update} 目前是占位实现：只校验入参并返回成功，不写库；{@code detail}、{@code delete}
 * 是真实读写（删除走逻辑删除）。
 * <p>
 * 状态口径：{@code status} 0 未开始 → 1 进行中 → 2 批改中 → 3 已完成，只有 3 才算成绩可用；
 * 数据按 {@code tenantId} 隔离，查询与写入都必须带上租户条件。
 */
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