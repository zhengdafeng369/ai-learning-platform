package com.ai.learning.modules.teacher.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.teacher.dto.TeacherDTO;
import com.ai.learning.modules.teacher.dto.TeacherQueryDTO;
import com.ai.learning.modules.teacher.service.TeacherService;
import com.ai.learning.modules.teacher.vo.TeacherVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/teacher")
@Tag(name = "教师管理")
public class TeacherController extends BaseController {

    private final TeacherService teacherService;

    @GetMapping("/page")
    @Operation(summary = "分页查询教师")
    public Result<PageResult<TeacherVO>> page(TeacherQueryDTO query) {
        return success(teacherService.pageQuery(query));
    }

    @GetMapping("/filter-options")
    public Result<java.util.List<TeacherService.FilterTeacher>> filterOptions() {
        return success(teacherService.filterOptions());
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询教师")
    public Result<PageResult<TeacherVO>> list() {
        return success(teacherService.list());
    }


    @GetMapping("/{id}")
    @Operation(summary = "教师详情")
    public Result<TeacherVO> detail(@PathVariable Long id) {
        return success(teacherService.getDetail(id));
    }

    @PostMapping
    @Operation(summary = "新增教师")
    public Result<Void> add(@Valid @RequestBody TeacherDTO dto) {
        teacherService.addTeacher(dto);
        return success();
    }

    public record TeacherImport(Long tenantId, List<TeacherDTO> teachers) {}

    @PostMapping("/import")
    @Operation(summary = "按同一机构批量创建教师")
    public Result<Void> importTeachers(@RequestBody TeacherImport command) {
        teacherService.importTeachers(command.tenantId(), command.teachers());
        return success();
    }

    @PutMapping
    @Operation(summary = "编辑教师")
    public Result<Void> update(@Valid @RequestBody TeacherDTO dto) {
        teacherService.updateTeacher(dto);
        return success();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除教师")
    public Result<Void> delete(@PathVariable Long id) {
        teacherService.deleteTeacher(id);
        return success();
    }

    @PutMapping("/{id}/reset-password")
    @Operation(summary = "重置教师密码")
    public Result<Void> resetPassword(@PathVariable Long id, @RequestParam(required = false) String newPassword,
                                      @RequestBody(required = false) PasswordReset body) {
        teacherService.resetPassword(id, body != null ? body.newPassword() : newPassword);
        return success();
    }


    public record PasswordReset(String newPassword) {}
}