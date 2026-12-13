package com.ai.learning.modules.course.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.service.CourseScheduleService;
import com.ai.learning.modules.course.service.LessonHistory;
import com.ai.learning.modules.course.service.MonthlyTeachingPayroll;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;
import java.util.List;
import com.ai.learning.modules.course.vo.CourseScheduleVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/course/schedule")
@Tag(name = "排课管理")
public class CourseScheduleController extends BaseController {

    private final CourseScheduleService scheduleService;
    private final LessonHistory lessonHistory;
    private final MonthlyTeachingPayroll payroll;
    private final com.ai.learning.modules.course.service.TeachingRangePayroll rangePayroll;

    private final com.ai.learning.modules.course.service.TeacherAvailability availability;

    @GetMapping("/availability/{teacherId}")
    public Result<List<com.ai.learning.modules.course.service.TeacherAvailability.Window>> teacherAvailability(
            @PathVariable Long teacherId) {
        return success(availability.read(teacherId));
    }

    @PutMapping("/availability/{teacherId}")
    public Result<Void> saveTeacherAvailability(@PathVariable Long teacherId,
            @RequestBody com.ai.learning.modules.course.service.TeacherAvailability.Update update) {
        availability.save(teacherId, update);
        return success();
    }

    @GetMapping("/mine")
    public Result<List<LessonHistory.Lesson>> mine(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean history) {
        return success(lessonHistory.mine(from, to, history));
    }

    public record StudentLeave(String reason) {}

    @PutMapping("/mine/{id}/leave")
    public Result<Void> requestStudentLeave(@PathVariable Long id, @RequestBody StudentLeave command) {
        scheduleService.requestStudentLeave(id, command.reason());
        return success();
    }

    @GetMapping("/history")
    public Result<List<LessonHistory.Lesson>> history(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return success(lessonHistory.institution(from, to));
    }

    @GetMapping("/records")
    public Result<LessonHistory.TeachingRecords> teachingRecords(
            @RequestParam(required = false) Long teacherId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return success(lessonHistory.teachingRecords(teacherId, from, to));
    }

    @GetMapping("/payroll")
    public Result<List<MonthlyTeachingPayroll.Salary>> payroll(@RequestParam String month) {
        return success(payroll.statement(month));
    }

    @PutMapping("/payroll/{teacherId}")
    public Result<Void> settle(@PathVariable Long teacherId, @RequestParam String month,
                               @RequestParam(required = false) java.math.BigDecimal expectedTotal) {
        payroll.settle(month, teacherId, expectedTotal);
        return success();
    }

    @GetMapping("/payroll/{teacherId}/range")
    public Result<com.ai.learning.modules.course.service.TeachingRangePayroll.Context> settlementContext(@PathVariable Long teacherId) {
        return success(rangePayroll.context(teacherId));
    }

    @GetMapping("/payroll/{teacherId}/range/preview")
    public Result<com.ai.learning.modules.course.service.TeachingRangePayroll.Preview> settlementPreview(
            @PathVariable Long teacherId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        return success(rangePayroll.preview(teacherId, end));
    }

    public record RangeConfirmation(LocalDate endDate, String previewKey) {}

    @PutMapping("/payroll/{teacherId}/range")
    public Result<Void> settleRange(@PathVariable Long teacherId, @RequestBody RangeConfirmation confirmation) {
        rangePayroll.settle(teacherId, confirmation.endDate(), confirmation.previewKey());
        return success();
    }

    @GetMapping("/plan-page")
    @Operation(summary = "分页查询课程计划")
    public Result<PageResult<CourseScheduleVO>> planPage(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String teacherName,
            @RequestParam(required = false) Long teacherId,
            @RequestParam(required = false) Integer status) {
        return success(scheduleService.planPageQuery(pageNum, pageSize, classId, startDate, endDate, status, teacherName, teacherId));
    }

    @GetMapping("/plan-teachers")
    public Result<List<CourseScheduleService.PlanTeacherOption>> planTeacherOptions() {
        return success(scheduleService.planTeacherOptions());
    }

    @GetMapping("/page")
    @Operation(summary = "分页查询排课")
    public Result<PageResult<CourseScheduleVO>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String studentName,
            @RequestParam(required = false) String teacherName,
            @RequestParam(required = false) Integer weekDay,
            @RequestParam(required = false) Integer status) {
        return success(scheduleService.pageQuery(pageNum, pageSize, studentName, teacherName, weekDay, status));
    }

    @GetMapping("/{id}/students")
    public Result<List<CourseScheduleService.PlanStudent>> planStudents(@PathVariable Long id) {
        return success(scheduleService.planStudents(id));
    }

    @GetMapping("/{id}/teachers")
    public Result<List<CourseScheduleService.TeacherOption>> planTeachers(@PathVariable Long id) {
        return success(scheduleService.planTeachers(id));
    }

    @GetMapping("/{id}")
    @Operation(summary = "排课详情")
    public Result<CourseScheduleVO> detail(@PathVariable Long id) {
        return success(scheduleService.getDetail(id));
    }

    @PostMapping
    @Operation(summary = "新增排课")
    public Result<Void> add(@RequestBody CourseScheduleDTO dto) {
        scheduleService.add(dto);
        return success();
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑排课")
    public Result<Void> update(@PathVariable Long id, @RequestBody CourseScheduleDTO dto) {
        dto.setId(id);
        scheduleService.update(dto);
        return success();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除排课")
    public Result<Void> delete(@PathVariable Long id) {
        scheduleService.delete(id);
        return success();
    }


}