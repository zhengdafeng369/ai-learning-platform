package com.ai.learning.modules.classRecord.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.classRecord.service.ClassRecordService;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/class-record")
@Tag(name = "上课记录")
public class ClassRecordController extends BaseController {

    private final ClassRecordService recordService;

    @GetMapping("/page")
    @Operation(summary = "分页查询")
    public Result<PageResult<ClassRecordVO>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Long scheduleId) {
        return success(recordService.pageQuery(pageNum, pageSize, classId, status, scheduleId));
    }

    @PostMapping("/create-from-schedule")
    @Operation(summary = "从排课计划生成上课记录")
    public Result<Void> createFromSchedule(@RequestBody Map<String, String> params) {
        Long scheduleId = Long.valueOf(params.get("scheduleId"));
        LocalDate courseDate = LocalDate.parse(params.get("courseDate"));
        recordService.createRecordsFromSchedule(scheduleId, courseDate);
        return success();
    }

    @PutMapping("/{id}/sign")
    @Operation(summary = "签到")
    public Result<Void> sign(@PathVariable Long id) {
        recordService.sign(id); return success();
    }

    @PutMapping("/{id}/absent")
    @Operation(summary = "登记学生缺勤")
    public Result<Void> absent(@PathVariable Long id) {
        recordService.recordAbsence(id);
        return success();
    }

    @PutMapping("/{id}/complete")
    @Operation(summary = "完成")
    public Result<Void> complete(@PathVariable Long id, @RequestBody Map<String, Object> params) {
        String performance = params.get("performance") != null ? params.get("performance").toString() : null;
        Integer homeworkDone = params.get("homeworkDone") != null ? Integer.valueOf(params.get("homeworkDone").toString()) : null;
        recordService.complete(id, performance, homeworkDone);
        return success();
    }

    @PutMapping("/{id}/cancel")
    @Operation(summary = "取消课程")
    public Result<Void> cancel(@PathVariable Long id, @RequestParam String reason) {
        recordService.cancel(id, reason); return success();
    }

    @PutMapping("/{id}/leave")
    @Operation(summary = "学生请假")
    public Result<Void> leave(@PathVariable Long id, @RequestParam String reason) {
        recordService.leave(id, reason); return success();
    }

    @PutMapping("/teacher-leave")
    @Operation(summary = "已停用的教师请假入口")
    public Result<Void> teacherLeave() {
        throw new com.ai.learning.framework.exception.BusinessException("请在课程计划中调课或取消课程");
    }

    @PutMapping("/{id}/reschedule")
    @Operation(summary = "调课")
    public Result<Void> reschedule(@PathVariable Long id, @RequestBody Map<String, Object> params) {
        LocalDate newDate = params.get("courseDate") != null ? LocalDate.parse(params.get("courseDate").toString()) : null;
        String newStartTime = params.get("startTime") != null ? params.get("startTime").toString() : null;
        String newEndTime = params.get("endTime") != null ? params.get("endTime").toString() : null;
        Long newTeacherId = params.get("teacherId") != null ? Long.valueOf(params.get("teacherId").toString()) : null;
        String newClassroom = params.get("classroom") != null ? params.get("classroom").toString() : null;
        String reason = params.get("reason") != null ? params.get("reason").toString() : "";
        recordService.reschedule(id, newDate, newStartTime, newEndTime, newTeacherId, newClassroom, reason);
        return success();
    }

    @PostMapping("/summary")
    @Operation(summary = "保存课程总结")
    public Result<Void> saveSummary(@RequestBody Map<String, Object> params) {
        Long scheduleId = Long.valueOf(params.get("scheduleId").toString());
        Long classId = Long.valueOf(params.get("classId").toString());
        LocalDate courseDate = LocalDate.parse(params.get("courseDate").toString());
        String teachingSummary = params.get("teachingSummary") != null ? params.get("teachingSummary").toString() : null;
        String homeworkAssigned = params.get("homeworkAssigned") != null ? params.get("homeworkAssigned").toString() : null;
        String teacherRemark = params.get("teacherRemark") != null ? params.get("teacherRemark").toString() : null;
        recordService.saveSummary(scheduleId, classId, courseDate, teachingSummary, homeworkAssigned, teacherRemark);
        return success();
    }


    @GetMapping("/{id}")
    public Result<ClassRecordVO> detail(@PathVariable Long id) {
        return Result.success(recordService.getDetail(id));
    }
}