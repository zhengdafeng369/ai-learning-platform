package com.ai.learning.modules.teacherStudent.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.teacherStudent.convert.TeacherStudentConvert;
import com.ai.learning.modules.teacherStudent.service.TeacherStudentService;
import com.ai.learning.modules.teacherStudent.entity.TeacherStudent;
import com.ai.learning.modules.teacherStudent.dto.TeacherStudentDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 教师与学生关系接口，路由前缀 {@code /teacherStudent}。
 *
 * <p>提供基础 CRUD，直接透传 MyBatis-Plus 的 save/update/remove；
 * 业务上的师生绑定请使用学生模块的分配接口（会校验同机构与启用状态），
 * 本控制器不做租户与角色校验。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/teacherStudent")
@Tag(name = "老师与学生关系表")
public class TeacherStudentController extends BaseController {

    private final TeacherStudentService  teacherStudentService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Boolean> add(@Validated @RequestBody TeacherStudentDTO dto){
        TeacherStudent entity = TeacherStudentConvert.INSTANCE.toEntity(dto);
        return success(teacherStudentService.save(entity));
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Boolean> update(@Validated @RequestBody TeacherStudentDTO dto){
        TeacherStudent entity = TeacherStudentConvert.INSTANCE.toEntity(dto);
        return success(teacherStudentService.updateById(entity));
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<TeacherStudent> detail(Long id){
        return success(teacherStudentService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        teacherStudentService.removeById(id);

        return success();
    }

}