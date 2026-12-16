package com.ai.learning.modules.course.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.course.service.CourseService;
import com.ai.learning.modules.course.entity.Course;
import com.ai.learning.modules.course.dto.CourseDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 课程主数据接口，路由前缀 {@code /course}。
 *
 * <p>当前仅开放详情与删除，新增/修改为占位实现（未调用 Service），
 * 真正的课程维护入口在班级与排课模块，请不要依赖这里的 add/update。</p>
 *
 * <p>租户隔离由 Service 与框架上下文完成，控制器不做额外权限判断。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/course")
@Tag(name = "课程信息表")
public class CourseController extends BaseController {

    private final CourseService  courseService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody CourseDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody CourseDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<Course> detail(Long id){

        return success(
                courseService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        courseService.removeById(id);

        return success();
    }

}