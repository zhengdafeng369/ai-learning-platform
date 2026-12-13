package com.ai.learning.modules.studentParent.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.studentParent.convert.StudentParentConvert;
import com.ai.learning.modules.studentParent.service.StudentParentService;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import com.ai.learning.modules.studentParent.dto.StudentParentDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/studentParent")
@Tag(name = "学生与家长关系表")
public class StudentParentController extends BaseController {

    private final StudentParentService  studentParentService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Boolean> add(@Validated @RequestBody StudentParentDTO dto){
        StudentParent entity = StudentParentConvert.INSTANCE.toEntity(dto);
        studentParentService.save(entity);
        return success(true);
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Boolean   > update(@Validated @RequestBody StudentParentDTO dto){
        StudentParent entity = StudentParentConvert.INSTANCE.toEntity(dto);
        studentParentService.updateById(entity);
        return success(true);
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<StudentParent> detail(Long id){

        return success(
                studentParentService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        studentParentService.removeById(id);

        return success();
    }

}