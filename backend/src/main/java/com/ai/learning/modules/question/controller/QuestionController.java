package com.ai.learning.modules.question.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.question.service.QuestionService;
import com.ai.learning.modules.question.entity.Question;
import com.ai.learning.modules.question.dto.QuestionDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 题目维护与查询接口（路由前缀 /question）。
 *
 * <p>现状：add/update 为占位实现，仅做参数校验后返回成功，不会落库；真实题目写入由练习批改链路完成。
 * detail 直接透传实体，未做字段裁剪，返回内容包含软删除标记与时间戳。
 * 所有操作依赖框架租户上下文，跨租户 ID 无法命中数据。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/question")
@Tag(name = "题目表，每个题目关联一个知识点（后续可扩展多知识点）")
public class QuestionController extends BaseController {

    private final QuestionService  questionService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody QuestionDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody QuestionDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<Question> detail(Long id){

        return success(
                questionService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        questionService.removeById(id);

        return success();
    }

}