package com.ai.learning.modules.courseStudent.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.courseStudent.service.CourseStudentService;
import com.ai.learning.modules.courseStudent.entity.CourseStudent;
import com.ai.learning.modules.courseStudent.dto.CourseStudentDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 课程学生关联接口，路由前缀 {@code /courseStudent}。
 *
 * <p>当前仅开放详情与删除，新增/修改为占位实现（未调用 Service）；
 * 学生报名的实际维护入口在班级与排课模块，不要依赖这里的 add/update。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/courseStudent")
@Tag(name = "课程学生关联表")
public class CourseStudentController extends BaseController {

    private final CourseStudentService  courseStudentService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody CourseStudentDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody CourseStudentDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<CourseStudent> detail(Long id){

        return success(
                courseStudentService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        courseStudentService.removeById(id);

        return success();
    }

}