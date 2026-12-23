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

/**
 * 机构内学生管理接口：列表、详情、增改删、批量导入、重置密码，以及学生与教师的关联维护。
 *
 * <p>可见范围与写权限由服务层的 StaffAccess 判定：机构管理员可管理全机构学生，
 * 教师只能看到与自己有关联的学生且不能增删改；平台管理员需显式指定目标机构。
 * 敏感字段（身份证、生日、地址）只对管理员返回；年级必须是 12 个「学段+年级」组合值之一。
 * 学生与家长的绑定关系不在本控制器，见 studentParent 模块。
 */
@RestController
@Validated
@RequiredArgsConstructor
@RequestMapping("/api/student")
@Tag(name = "学生管理")
public class StudentController extends BaseController {

    private final StudentService studentService;
    private final StudentTeacherAssignments assignments;

    /**
     * 学生分页列表，查询条件见 StudentQueryDTO；非管理员只能看到自己关联的学生。
     */
    @GetMapping("/page")
    @Operation(summary = "分页查询学生")
    public Result<PageResult<StudentVO>> page(StudentQueryDTO query) {
        return success(studentService.pageQuery(query));
    }

    /**
     * 学生详情；不在可见范围内的学生按「不存在」处理。
     */
    @GetMapping("/{id}")
    @Operation(summary = "学生详情")
    public Result<StudentVO> detail(@PathVariable Long id) {
        return success(studentService.getDetail(id));
    }

    /**
     * 新增学生（仅机构管理员）：同时创建登录账号与学生档案，占用一个学生名额。
     */
    @PostMapping
    @Operation(summary = "新增学生")
    public Result<Void> add(@Valid @RequestBody StudentDTO dto) {
        studentService.addStudent(dto);
        return success();
    }

    /**
     * 编辑学生（仅机构管理员）：开启已停用账号会重新占用名额。请提交完整表单，未传的 status 会被清空。
     */
    @PutMapping
    @Operation(summary = "编辑学生")
    public Result<Void> update(@Valid @RequestBody StudentDTO dto) {
        studentService.updateStudent(dto);
        return success();
    }

    /**
     * 删除学生（仅机构管理员）：逻辑删除账号，历史练习与班级关系保留。
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除学生")
    public Result<Void> delete(@PathVariable Long id) {
        studentService.deleteStudent(id);
        return success();
    }

    /**
     * 重置学生密码（仅机构管理员）。新密码可来自请求体或查询参数，为空会被密码规则拒绝。
     */
    @PutMapping("/{id}/reset-password")
    @Operation(summary = "重置学生密码")
    public Result<Void> resetPassword(@PathVariable Long id, @RequestParam(required = false) String newPassword,
                                      @RequestBody(required = false) PasswordReset body) {
        studentService.resetPassword(id, body != null ? body.newPassword() : newPassword);
        return success();
    }

    /** 学生端登录开关（C）请求体。 */
    public record StudentAccessSwitch(Boolean enabled) {}

    /**
     * 设置学生是否允许登录学生端（C），仅机构/平台管理员可用，默认关闭。
     * 开启后仍需学生端总开关（A）与所属机构开关（B，独立学生除外）同时开启。
     */
    @PutMapping("/{id}/student-access")
    @Operation(summary = "设置学生端登录权限")
    public Result<Void> studentAccess(@PathVariable Long id, @RequestBody StudentAccessSwitch change) {
        studentService.setStudentAccess(id, change.enabled());
        return success();
    }

    /**
     * 批量导入学生（仅机构管理员）：1~100 条，整批同一机构、同一事务，任一行失败整批回滚。
     */
    @PostMapping("/import")
    public Result<Void> importStudents(@RequestBody List<StudentDTO> students) {
        studentService.importStudents(students);
        return success();
    }

    /**
     * 查看学生已关联的教师列表。
     */
    @GetMapping("/{id}/teachers")
    public Result<List<StudentTeacherAssignments.Teacher>> teachers(@PathVariable Long id) {
        return success(assignments.list(id));
    }

    /**
     * 为学生关联一名教师（影响教师能看到的学情范围），重复关联需由服务层幂等处理。
     */
    @PutMapping("/{id}/teachers/{teacherId}")
    public Result<Void> assignTeacher(@PathVariable Long id, @PathVariable Long teacherId) {
        assignments.assign(id, teacherId);
        return success();
    }

    /**
     * 解除学生与教师的关联，解除后该教师不再能看到此学生的学情。
     */
    @DeleteMapping("/{id}/teachers/{teacherId}")
    public Result<Void> unassignTeacher(@PathVariable Long id, @PathVariable Long teacherId) {
        assignments.unassign(id, teacherId);
        return success();
    }
    /**
     * 重置密码的请求体，等价于查询参数 newPassword。
     */
    public record PasswordReset(String newPassword) {}
}