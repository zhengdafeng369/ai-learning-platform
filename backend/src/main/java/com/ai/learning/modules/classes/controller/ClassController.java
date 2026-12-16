package com.ai.learning.modules.classes.controller;

import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.classRecord.vo.ClassStudentVO;
import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.service.ClassService;
import com.ai.learning.modules.classes.vo.ClassVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;

/**
 * 班级管理接口，路由前缀 {@code /api/student/class}。
 *
 * <p>提供班级列表、详情、增删改、学生名单、排课预查与计划生成。控制器只负责
 * 参数绑定与日志，租户隔离、成员同步与排课冲突校验全部在 {@link ClassService}。</p>
 *
 * <p>路径中同时存在 {@code /{id}} 与固定路径（如 {@code /list}、{@code /page}），
 * 新增子路径时注意避免被 {@code /{id}} 抢先匹配。</p>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/student/class")
@Tag(name = "班级管理")
public class ClassController extends BaseController {

    private final ClassService classService;


    /** 班级学生名单，供点名与上课记录页使用。 */
    @GetMapping("/{classId}/students")
    public Result<List<ClassStudentVO>> getClassStudents(@PathVariable Long classId) {
        List<ClassStudentVO> students = classService.getClassStudents(classId);
        return success(students);
    }

    /** 获取班级名称列表（下拉框用） */
    @GetMapping("/list")
    @Operation(summary = "获取班级名称列表")
    public Result<List<String>> list() {
        List<String> list = classService.getClassNameList();
        log.info("[班级API] 获取班级名称列表，共{}个", list.size());
        return success(list);
    }

    /** 分页查询班级 */
    @GetMapping("/page")
    @Operation(summary = "分页查询班级列表")
    public Result<PageResult<StudentClass>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String className,
            @RequestParam(required = false) String gradeCode,
            @RequestParam(required = false) Integer status) {
        return success(classService.pageQuery(pageNum, pageSize, className, gradeCode, status));
    }

    /** 新增班级（简单版） */
    @PostMapping
    @Operation(summary = "新增班级（简单版）")
    public Result<Void> add(@Valid @RequestBody StudentClass entity) {
        log.info("[班级API] 新增班级：{}", entity.getClassName());
        classService.addClass(entity);
        return success();
    }

    /** 排课预查：保存前返回教室占用与学生时间冲突提示，只读不写库。 */
    @PostMapping("/schedule-preview")
    @Operation(summary = "预查教室占用和学生课时冲突")
    public Result<ScheduleConflicts.Preview> previewSchedule(
            @RequestBody ClassCreateDTO dto) {
        return success(classService.previewSchedule(dto));
    }

    /** 新建班级课程（含教师、学生、排课） */
    @PostMapping("/with-details")
    @Operation(summary = "新建班级课程（含教师、学生、排课）")
    public Result<Void> addWithDetails(@RequestBody ClassCreateDTO dto) {
        log.info("[班级API] 新建班级课程：{}", dto.getClassName());
        classService.addClassWithDetails(dto);
        log.info("[班级API] 新建班级课程成功：{}", dto.getClassName());
        return success();
    }

    /** 编辑班级课程（完整版） */
    @PutMapping("/{id}")
    @Operation(summary = "编辑班级课程")
    public Result<Void> update(@PathVariable Long id, @RequestBody ClassCreateDTO dto) {
        log.info("[班级API] 编辑班级课程：ID={}, 名称={}", id, dto.getClassName());
        dto.setId(id);
        classService.updateClassWithDetails(dto);
        log.info("[班级API] 编辑班级课程成功：ID={}", id);
        return success();
    }

    /** 删除班级 */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除班级")
    public Result<Void> delete(@PathVariable Long id) {
        log.info("[班级API] 删除班级：ID={}", id);
        classService.deleteClass(id);
        log.info("[班级API] 删除班级成功：ID={}", id);
        return success();
    }

    /** 班级详情 */
    @GetMapping("/{id}")
    @Operation(summary = "班级详情")
    public Result<ClassVO> detail(@PathVariable Long id) {
        log.debug("[班级API] 查询班级详情：ID={}", id);
        ClassVO vo = classService.getDetail(id);
        return success(vo);
    }

    /** 按班级已配置的每周时段补齐上课计划，可重复调用且不会重复生成课次。 */
    @PostMapping("/{id}/generate-plan")
    @Operation(summary = "生成上课计划")
    public Result<Void> generatePlan(@PathVariable Long id) {
        classService.generatePlan(id);
        return success();
    }
}