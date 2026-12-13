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