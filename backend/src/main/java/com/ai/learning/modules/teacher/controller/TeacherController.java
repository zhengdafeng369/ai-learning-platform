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

/**
 * 教师管理接口，路由前缀 {@code /api/teacher}。
 *
 * <p>覆盖分页、筛选下拉、详情、增删改、批量导入与密码重置。控制器只做参数绑定，
 * 租户归属、账号与档案双表同步均由 {@link TeacherService} 负责。</p>
 *
 * <p>注意 {@code /list} 实际返回分页结构而非纯数组，且不可与 {@code /{id}} 混用返回类型。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/teacher")
@Tag(name = "教师管理")
public class TeacherController extends BaseController {

    private final TeacherService teacherService;

    /** 教师分页查询，查询条件由 {@link TeacherQueryDTO} 绑定。 */
    @GetMapping("/page")
    @Operation(summary = "分页查询教师")
    public Result<PageResult<TeacherVO>> page(TeacherQueryDTO query) {
        return success(teacherService.pageQuery(query));
    }

    /** 教师筛选下拉数据，含学科与所属机构名。 */
    @GetMapping("/filter-options")
    public Result<java.util.List<TeacherService.FilterTeacher>> filterOptions() {
        return success(teacherService.filterOptions());
    }

    /** 教师精简列表，返回结构仍是分页对象，前端按 records 取值。 */
    @GetMapping("/list")
    @Operation(summary = "分页查询教师")
    public Result<PageResult<TeacherVO>> list() {
        return success(teacherService.list());
    }


    /** 教师详情，含课时与学生数量统计。 */
    @GetMapping("/{id}")
    @Operation(summary = "教师详情")
    public Result<TeacherVO> detail(@PathVariable Long id) {
        return success(teacherService.getDetail(id));
    }

    /** 新增单个教师，同时创建登录账号与教师档案。 */
    @PostMapping
    @Operation(summary = "新增教师")
    public Result<Void> add(@Valid @RequestBody TeacherDTO dto) {
        teacherService.addTeacher(dto);
        return success();
    }

    /** 批量导入请求体，所有教师统一归入 {@code tenantId} 指定的机构。 */
    public record TeacherImport(Long tenantId, List<TeacherDTO> teachers) {}

    /** 按同一机构批量创建教师，任一账号创建失败会整体回滚。 */
    @PostMapping("/import")
    @Operation(summary = "按同一机构批量创建教师")
    public Result<Void> importTeachers(@RequestBody TeacherImport command) {
        teacherService.importTeachers(command.tenantId(), command.teachers());
        return success();
    }

    /** 编辑教师，账号与档案字段同时更新。 */
    @PutMapping
    @Operation(summary = "编辑教师")
    public Result<Void> update(@Valid @RequestBody TeacherDTO dto) {
        teacherService.updateTeacher(dto);
        return success();
    }

    /** 删除教师（逻辑删除），存在未结清课时等限制时由服务层拒绝。 */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除教师")
    public Result<Void> delete(@PathVariable Long id) {
        teacherService.deleteTeacher(id);
        return success();
    }

    /**
     * 重置教师密码。
     *
     * <p>新密码可放在请求体 {@code newPassword} 或查询参数中，请求体优先级更高；
     * 两者都为空时由服务层套用默认规则。</p>
     */
    @PutMapping("/{id}/reset-password")
    @Operation(summary = "重置教师密码")
    public Result<Void> resetPassword(@PathVariable Long id, @RequestParam(required = false) String newPassword,
                                      @RequestBody(required = false) PasswordReset body) {
        teacherService.resetPassword(id, body != null ? body.newPassword() : newPassword);
        return success();
    }


    /** 重置密码请求体，与查询参数二选一。 */
    public record PasswordReset(String newPassword) {}
}