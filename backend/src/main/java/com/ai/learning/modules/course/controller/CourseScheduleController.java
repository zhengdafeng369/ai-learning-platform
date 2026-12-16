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

/**
 * 排课与课时结算接口，路由前缀 {@code /api/course/schedule}。
 *
 * <p>聚合了四类职责：排课增删改查与状态流转（{@code scheduleService}）、
 * 个人/机构课时历史（{@code lessonHistory}）、教师月度与区间薪资结算
 * （{@code payroll}/{@code rangePayroll}）、教师可上课时间维护
 * （{@code availability}）。控制器只做参数绑定与透传，权限与租户校验
 * 全部下沉在对应 Service。</p>
 *
 * <p>注意：结算类接口带写库副作用，且 {@code settle} 系列要求传入预期的
 * 结算总额/预览指纹做二次确认，避免页面数据过期导致重复结算。</p>
 */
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

    /** 读取教师可上课时间窗口，供排课前校验教师档期。 */
    @GetMapping("/availability/{teacherId}")
    public Result<List<com.ai.learning.modules.course.service.TeacherAvailability.Window>> teacherAvailability(
            @PathVariable Long teacherId) {
        return success(availability.read(teacherId));
    }

    /** 覆盖保存教师可上课时间窗口，属教师个人配置，写库前会做区间合法性校验。 */
    @PutMapping("/availability/{teacherId}")
    public Result<Void> saveTeacherAvailability(@PathVariable Long teacherId,
            @RequestBody com.ai.learning.modules.course.service.TeacherAvailability.Update update) {
        availability.save(teacherId, update);
        return success();
    }

    /**
     * 当前登录账号（学生或教师）自己的课时列表。
     *
     * @param history 为 true 时包含历史已结束课次，false 时只看当前有效课次
     */
    @GetMapping("/mine")
    public Result<List<LessonHistory.Lesson>> mine(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean history) {
        return success(lessonHistory.mine(from, to, history));
    }

    /** 学生请假请求体，服务端会把 {@code reason} 截断校验到 200 字以内。 */
    public record StudentLeave(String reason) {}

    /** 学生本人为指定课次提交请假，仅学生身份可用，重复提交幂等。 */
    @PutMapping("/mine/{id}/leave")
    public Result<Void> requestStudentLeave(@PathVariable Long id, @RequestBody StudentLeave command) {
        scheduleService.requestStudentLeave(id, command.reason());
        return success();
    }

    /** 机构维度课时历史，管理员按日期区间查看全体教师的授课记录。 */
    @GetMapping("/history")
    public Result<List<LessonHistory.Lesson>> history(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return success(lessonHistory.institution(from, to));
    }

    /** 授课记录明细，可按教师与日期区间过滤，是课时统计与薪资核算的凭据来源。 */
    @GetMapping("/records")
    public Result<LessonHistory.TeachingRecords> teachingRecords(
            @RequestParam(required = false) Long teacherId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return success(lessonHistory.teachingRecords(teacherId, from, to));
    }

    /**
     * 教师月度课时薪资明细分页。
     *
     * @param month 结算月份，格式 yyyy-MM
     */
    @GetMapping("/payroll")
    public Result<List<MonthlyTeachingPayroll.Salary>> payroll(@RequestParam String month) {
        return success(payroll.statement(month));
    }

    /**
     * 确认结清某教师指定月份的课时薪资。
     *
     * @param expectedTotal 前端当前看到的合计金额，用于乐观校验；与库中重算结果不一致时拒绝结算，
     *                      防止多标签页或数据过期造成重复结算
     */
    @PutMapping("/payroll/{teacherId}")
    public Result<Void> settle(@PathVariable Long teacherId, @RequestParam String month,
                               @RequestParam(required = false) java.math.BigDecimal expectedTotal) {
        payroll.settle(month, teacherId, expectedTotal);
        return success();
    }

    /** 区间结算上下文：返回上次结算截止日与基础薪资等前置信息，供结算页初始化。 */
    @GetMapping("/payroll/{teacherId}/range")
    public Result<com.ai.learning.modules.course.service.TeachingRangePayroll.Context> settlementContext(@PathVariable Long teacherId) {
        return success(rangePayroll.context(teacherId));
    }

    /**
     * 区间结算试算，只读不写库。
     *
     * @param end 结算截止日
     * @return 试算结果含可结算区间、明细与用于提交的预览指纹
     */
    @GetMapping("/payroll/{teacherId}/range/preview")
    public Result<com.ai.learning.modules.course.service.TeachingRangePayroll.Preview> settlementPreview(
            @PathVariable Long teacherId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        return success(rangePayroll.preview(teacherId, end));
    }

    /** 区间结算确认请求体；{@code previewKey} 必须与试算返回一致，否则视为数据已变化。 */
    public record RangeConfirmation(LocalDate endDate, String previewKey) {}

    /** 确认区间结算，写库并锁定该区间的薪资记录，{@code previewKey} 不匹配时拒绝执行。 */
    @PutMapping("/payroll/{teacherId}/range")
    public Result<Void> settleRange(@PathVariable Long teacherId, @RequestBody RangeConfirmation confirmation) {
        rangePayroll.settle(teacherId, confirmation.endDate(), confirmation.previewKey());
        return success();
    }

    /**
     * 分页查询课程计划（排课计划视图）。
     * <p>
     * 只读；班级、日期区间、教师与状态均为可选过滤条件，权限与租户可见范围由 Service 收窄。
     *
     * @param pageNum     页码，从 1 开始，缺省 1
     * @param pageSize    每页条数，缺省 10
     * @param classId     班级 ID，为空表示不限
     * @param startDate   计划起始日，为空表示不限
     * @param endDate     计划截止日，为空表示不限
     * @param teacherName 教师姓名关键字，为空表示不限
     * @param teacherId   教师 ID，为空表示不限
     * @param status      计划状态，为空表示不限
     * @return 课程计划分页结果
     */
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

    /** 全量任课教师下拉（含所属机构名），管理员排课时使用。 */
    @GetMapping("/plan-teachers")
    public Result<List<CourseScheduleService.PlanTeacherOption>> planTeacherOptions() {
        return success(scheduleService.planTeacherOptions());
    }

    /**
     * 分页查询排课记录（学生姓名、教师姓名、星期与状态过滤）。
     * <p>
     * 只读；不写库。可见范围由 Service 按当前账号的租户与角色收窄，越权不会返回数据。
     *
     * @param pageNum     页码，从 1 开始，缺省 1
     * @param pageSize    每页条数，缺省 10
     * @param studentName 学生姓名关键字，为空表示不限
     * @param teacherName 教师姓名关键字，为空表示不限
     * @param weekDay     星期（1–7），为空表示不限
     * @param status      排课状态，为空表示不限
     * @return 排课分页结果
     */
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

    /** 计划页名单：返回该课次的学生与请假状态。 */
    @GetMapping("/{id}/students")
    public Result<List<CourseScheduleService.PlanStudent>> planStudents(@PathVariable Long id) {
        return success(scheduleService.planStudents(id));
    }

    /** 调课候选教师：限定为该校次所属机构内的在职教师。 */
    @GetMapping("/{id}/teachers")
    public Result<List<CourseScheduleService.TeacherOption>> planTeachers(@PathVariable Long id) {
        return success(scheduleService.planTeachers(id));
    }

    /** 排课详情，会校验租户与教师可见范围，越权返回业务异常。 */
    @GetMapping("/{id}")
    @Operation(summary = "排课详情")
    public Result<CourseScheduleVO> detail(@PathVariable Long id) {
        return success(scheduleService.getDetail(id));
    }

    /** 新增排课，仅管理员；写库前会锁定租户并做时间冲突与归属校验。 */
    @PostMapping
    @Operation(summary = "新增排课")
    public Result<Void> add(@RequestBody CourseScheduleDTO dto) {
        scheduleService.add(dto);
        return success();
    }

    /**
     * 编辑排课或执行状态流转，路径 ID 会覆盖请求体中的 ID。
     *
     * <p>{@code dto.operateType} 决定是普通编辑还是签到/下课/调课/取消/请假。</p>
     */
    @PutMapping("/{id}")
    @Operation(summary = "编辑排课")
    public Result<Void> update(@PathVariable Long id, @RequestBody CourseScheduleDTO dto) {
        dto.setId(id);
        scheduleService.update(dto);
        return success();
    }

    /** 删除排课，仅管理员；已签到或已完成的课次会被拒绝。 */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除排课")
    public Result<Void> delete(@PathVariable Long id) {
        scheduleService.delete(id);
        return success();
    }


}