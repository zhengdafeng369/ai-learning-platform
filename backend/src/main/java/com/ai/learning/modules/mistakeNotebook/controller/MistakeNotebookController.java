package com.ai.learning.modules.mistakeNotebook.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.mistakeNotebook.service.MistakeNotebookService;
import com.ai.learning.modules.mistakeNotebook.entity.MistakeNotebook;
import com.ai.learning.modules.mistakeNotebook.dto.MistakeNotebookDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/mistakeNotebook")
@Tag(name = "错题本，记录学生错题，用于后续练习")
public class MistakeNotebookController extends BaseController {

    private final MistakeNotebookService  mistakeNotebookService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody MistakeNotebookDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody MistakeNotebookDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<MistakeNotebook> detail(Long id){

        return success(
                mistakeNotebookService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        mistakeNotebookService.removeById(id);

        return success();
    }

}