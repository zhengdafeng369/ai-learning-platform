package com.ai.learning.modules.examResult.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.examResult.service.ExamResultService;
import com.ai.learning.modules.examResult.entity.ExamResult;
import com.ai.learning.modules.examResult.dto.ExamResultDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 考试成绩汇总接口（{@code /examResult}），一考试一学生一行，用于快速查询与排名。
 * <p>
 * 注意路径没有 {@code /api} 前缀，且整体在安全配置中被限制为超级管理员访问。
 * {@code add}、{@code update} 目前是占位实现：只校验入参并返回成功，不写库；{@code detail}、{@code delete}
 * 是真实读写（删除走逻辑删除）。
 * <p>
 * 汇总数据由批改链路生成，重复写入必须按「考试活动 + 学生」去重（更新而不是新增），
 * 否则排名会被同一学生的多条记录污染；读取时仍需按租户隔离。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/examResult")
@Tag(name = "考试成绩汇总，便于快速查询和排名")
public class ExamResultController extends BaseController {

    private final ExamResultService  examResultService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody ExamResultDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody ExamResultDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<ExamResult> detail(Long id){

        return success(
                examResultService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        examResultService.removeById(id);

        return success();
    }

}