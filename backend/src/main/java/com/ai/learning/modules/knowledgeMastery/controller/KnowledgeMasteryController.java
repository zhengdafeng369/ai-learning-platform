package com.ai.learning.modules.knowledgeMastery.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.knowledgeMastery.service.KnowledgeMasteryService;
import com.ai.learning.modules.knowledgeMastery.entity.KnowledgeMastery;
import com.ai.learning.modules.knowledgeMastery.dto.KnowledgeMasteryDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 学生知识点掌握度接口（{@code /knowledgeMastery}）。
 * <p>
 * 注意路径没有 {@code /api} 前缀，与多数业务接口不同，调用方不要自行拼 {@code /api}。
 * 当前 {@code add}、{@code update} 是占位实现：只返回成功、不写库；若要持久化掌握度，
 * 必须补齐写入逻辑并通过 {@code BaseEntity.tenantId} 保证租户隔离，同时按知识点 ID 做幂等（同一学生同一知识点只保留一行）。
 * <p>
 * 掌握度口径：{@code masteryLevel} 为 0–100 的百分制，由累计题数与正确次数推算，{@code trend} 表示相对上次的变化方向。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/knowledgeMastery")
@Tag(name = "学生知识点掌握度，用于动态跟踪学习效果")
public class KnowledgeMasteryController extends BaseController {

    private final KnowledgeMasteryService  knowledgeMasteryService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody KnowledgeMasteryDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody KnowledgeMasteryDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<KnowledgeMastery> detail(Long id){

        return success(
                knowledgeMasteryService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        knowledgeMasteryService.removeById(id);

        return success();
    }

}