package com.ai.learning.modules.teacherClass.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.teacherClass.service.TeacherClassService;
import com.ai.learning.modules.teacherClass.entity.TeacherClass;
import com.ai.learning.modules.teacherClass.dto.TeacherClassDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 教师与班级关系接口，路由前缀 {@code /teacherClass}。
 *
 * <p>当前仅开放详情与删除，新增/修改为占位实现（未调用 Service）；
 * 教师在班级中的实际关系通过班级模块的成员同步维护，不要依赖这里的 add/update。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/teacherClass")
@Tag(name = "老师与班级关系表")
public class TeacherClassController extends BaseController {

    private final TeacherClassService  teacherClassService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody TeacherClassDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody TeacherClassDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<TeacherClass> detail(Long id){

        return success(
                teacherClassService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        teacherClassService.removeById(id);

        return success();
    }

}