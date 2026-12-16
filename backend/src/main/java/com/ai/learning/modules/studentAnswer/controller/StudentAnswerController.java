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

/**
 * 学生逐题答题明细的维护接口（对错、得分、错误原因/类型）。
 *
 * <p>脚手架实现：add / update 未实现，只返回成功；detail / delete 按主键直连，未校验机构归属。
 * 真实的阅卷结果写入与修改走 practice 模块（批改、手工改判、错题本），本控制器目前不参与业务流程。
 */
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
    /**
     * 删除答题明细（逻辑删除），不重算整卷得分与错题本，请勿用它做业务回退。
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        studentAnswerService.removeById(id);

        return success();
    }

}