package com.ai.learning.modules.studentAnswer.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.studentAnswer.service.StudentAnswerService;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import com.ai.learning.modules.studentAnswer.dto.StudentAnswerDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/studentAnswer")
@Tag(name = "学生每道题的答题明细，记录对错、得分和错误原因")
public class StudentAnswerController extends BaseController {

    private final StudentAnswerService  studentAnswerService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody StudentAnswerDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody StudentAnswerDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<StudentAnswer> detail(Long id){

        return success(
                studentAnswerService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        studentAnswerService.removeById(id);

        return success();
    }

}