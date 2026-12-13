package com.ai.learning.modules.student.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.student.dto.StudentDTO;
import com.ai.learning.modules.student.dto.StudentQueryDTO;
import com.ai.learning.modules.student.service.StudentService;
import com.ai.learning.modules.student.vo.StudentVO;
import com.ai.learning.modules.teacherStudent.service.StudentTeacherAssignments;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import org.springframework.validation.annotation.Validated;
import java.util.List;

@RestController
@Validated
@RequiredArgsConstructor
@RequestMapping("/api/student")
@Tag(name = "学生管理")
public class StudentController extends BaseController {

    private final StudentService studentService;
    private final StudentTeacherAssignments assignments;

    @GetMapping("/page")
    @Operation(summary = "分页查询学生")
    public Result<PageResult<StudentVO>> page(StudentQueryDTO query) {
        return success(studentService.pageQuery(query));
    }

    @GetMapping("/{id}")
    @Operation(summary = "学生详情")
    public Result<StudentVO> detail(@PathVariable Long id) {
        return success(studentService.getDetail(id));
    }

    @PostMapping
    @Operation(summary = "新增学生")
    public Result<Void> add(@Valid @RequestBody StudentDTO dto) {
        studentService.addStudent(dto);
        return success();
    }

    @PutMapping
    @Operation(summary = "编辑学生")
    public Result<Void> update(@Valid @RequestBody StudentDTO dto) {
        studentService.updateStudent(dto);
        return success();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除学生")
    public Result<Void> delete(@PathVariable Long id) {
        studentService.deleteStudent(id);
        return success();
    }

    @PutMapping("/{id}/reset-password")
    @Operation(summary = "重置学生密码")
    public Result<Void> resetPassword(@PathVariable Long id, @RequestParam(required = false) String newPassword,
                                      @RequestBody(required = false) PasswordReset body) {
        studentService.resetPassword(id, body != null ? body.newPassword() : newPassword);
        return success();
    }

    @PostMapping("/import")
    public Result<Void> importStudents(@RequestBody List<StudentDTO> students) {
        studentService.importStudents(students);
        return success();
    }

    @GetMapping("/{id}/teachers")
    public Result<List<StudentTeacherAssignments.Teacher>> teachers(@PathVariable Long id) {
        return success(assignments.list(id));
    }

    @PutMapping("/{id}/teachers/{teacherId}")
    public Result<Void> assignTeacher(@PathVariable Long id, @PathVariable Long teacherId) {
        assignments.assign(id, teacherId);
        return success();
    }

    @DeleteMapping("/{id}/teachers/{teacherId}")
    public Result<Void> unassignTeacher(@PathVariable Long id, @PathVariable Long teacherId) {
        assignments.unassign(id, teacherId);
        return success();
    }
    public record PasswordReset(String newPassword) {}
}