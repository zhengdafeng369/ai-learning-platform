package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.service.ClassRecordService;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.student.service.StudentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 排课状态流转处理器：请假、调课、取消、签到、下课。
 *
 * <p>从 {@link CourseScheduleServiceImpl} 拆出。本类不开启事务，
 * 所有方法都在调用方（Service 的 {@code @Transactional} 方法）事务内执行，
 * 因此事务边界与拆分类之前完全一致。方法只修改传入实体的字段，
 * 落库由调用方统一 {@code updateById} 完成。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CourseScheduleOperations {

    static final String OPERATE_TYPE_LEAVE = "LEAVE";
    static final String OPERATE_TYPE_RESCHEDULE = "RESCHEDULE";
    static final String OPERATE_TYPE_CANCEL = "CANCEL";
    static final String OPERATE_TYPE_START = "START";

    static final int STATUS_PENDING = 0;      // 待上课
    static final int STATUS_STARTED = 1;      // 已签到
    static final int STATUS_CANCELLED = 2;    // 已取消
    static final int STATUS_COMPLETED = 4;
    static final int LEGACY_PENDING_DECISION = 3; // 旧数据只能调课或取消

    /** 上课记录-请假状态，与 classRecordService 口径一致。 */
    static final int RECORD_STATUS_ABSENT = 4;

    private final CourseScheduleQueries queries;
    private final CourseScheduleAssembler assembler;
    private final ClassRecordService classRecordService;
    private final StudentService studentService;
    private final JdbcTemplate db;
    private final com.ai.learning.modules.course.service.MonthlyTeachingPayroll payroll;

    /**
     * 按操作类型分发。
     *
     * @throws BusinessException 未知操作类型
     */
    void execute(CourseSchedule schedule, CourseScheduleDTO dto, String operateType) {
        switch (operateType) {
            case OPERATE_TYPE_LEAVE:
                leave(schedule, dto);
                break;
            case OPERATE_TYPE_RESCHEDULE:
                reschedule(schedule, dto);
                break;
            case OPERATE_TYPE_CANCEL:
                cancel(schedule, dto);
                break;
            case OPERATE_TYPE_START:
                start(schedule, dto);
                break;
            case "COMPLETE":
                complete(schedule);
                break;
            default:
                throw new BusinessException("不支持的课程操作");
        }
    }

    /**
     * 消费请假：把请假名单写入排课，已签到的课次同步把上课记录置为请假状态。
     *
     * <p>latest_leave_student_ids 只记录「本次新增」的请假学生，供前端高亮本次操作；
     * 完整请假名单始终以 leave_student_ids 为准。</p>
     */
    void leave(CourseSchedule schedule, CourseScheduleDTO dto) {
        CourseScheduleAssembler.validateStatusForLeave(schedule);

        requireOperationReason(dto);
        Set<Long> selected = new LinkedHashSet<>();
        if (StringUtils.hasText(dto.getLeaveStudentIds())) {
            try {
                Arrays.stream(dto.getLeaveStudentIds().split(",", -1)).map(String::strip)
                        .map(Long::parseLong).forEach(selected::add);
            } catch (NumberFormatException e) {
                throw new BusinessException("请选择有效的学生");
            }
        } else if (!dto.isReplaceLeaveStudents()) {
            throw new BusinessException("请选择请假学生");
        }
        boolean started = schedule.getStatus() == STATUS_STARTED;
        Set<Long> eligible = started
                ? queries.planRosters(List.of(schedule)).getOrDefault(schedule.getId(), Map.of()).keySet()
                : planStudentIds(schedule);
        Set<Long> previous = CourseScheduleAssembler.leaveStudentIds(schedule);
        if (!eligible.containsAll(selected)) throw new BusinessException("所选学生不属于本节课");
        Set<Long> added = new LinkedHashSet<>(selected);
        added.removeAll(previous);
        Set<Long> removed = new LinkedHashSet<>(previous);
        if (dto.isReplaceLeaveStudents()) {
            removed.removeAll(selected);
        } else {
            selected.addAll(previous);
            removed.clear();
        }
        Set<Long> latest = added.isEmpty() && removed.isEmpty() ? selected : added;
        if (dto.isReplaceLeaveStudents() && added.isEmpty() && !removed.isEmpty()) latest = selected;
        schedule.setLeaveStudentIds(selected.stream().map(String::valueOf).collect(Collectors.joining(",")));
        schedule.setLatestLeaveStudentIds(latest.stream().map(String::valueOf).collect(Collectors.joining(",")));
        schedule.setOperateType(OPERATE_TYPE_LEAVE);
        schedule.setOperateReason(dto.getOperateReason());
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(CourseScheduleQueries.getCurrentUserId());

        if (started) {
            classRecordService.updateAbsentStatus(schedule.getId(), selected);
            if (!removed.isEmpty()) {
                var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
                jdbc.update("""
                        UPDATE t_class_record SET status = 1
                        WHERE schedule_id = :schedule AND tenant_id = :tenant AND deleted = 0
                          AND status = 4 AND student_id IN (:students)
                        """, Map.of("schedule", schedule.getId(), "tenant", schedule.getTenantId(), "students", removed));
                log.info("[课程请假] 撤销请假并恢复上课记录，scheduleId={}, 人数={}", schedule.getId(), removed.size());
            }
        }
    }

    /**
     * 调课：首次调课时把原时间、原教师快照进 original_* 字段，供后续追溯。
     *
     * @throws BusinessException 未做任何修改、或课程已取消时抛出
     */
    void reschedule(CourseSchedule schedule, CourseScheduleDTO dto) {
        requireOperationReason(dto);
        if (schedule.getStatus() == STATUS_CANCELLED) {
            throw new BusinessException("已取消的课程不能调课");
        }

        if (schedule.getOriginalStartTime() == null) {
            schedule.setOriginalPlanDate(schedule.getPlanDate());
            schedule.setOriginalStartTime(schedule.getStartTime());
            schedule.setOriginalEndTime(schedule.getEndTime());
            schedule.setOriginalTeacherId(schedule.getTeacherId());
        }

        // 更新课程信息
        boolean hasChange = false;
        if (StringUtils.hasText(dto.getStartTime())) {
            schedule.setStartTime(dto.getStartTime());
            hasChange = true;
        }
        if (StringUtils.hasText(dto.getEndTime())) {
            schedule.setEndTime(dto.getEndTime());
            hasChange = true;
        }
        if (dto.getClassroom() != null) {
            schedule.setClassroom(dto.getClassroom().strip());
            hasChange = true;
        }
        if (dto.getTeacherId() != null) {
            schedule.setTeacherId(dto.getTeacherId());
            hasChange = true;
        }
        if (dto.getPlanDate() != null) {
            schedule.setPlanDate(dto.getPlanDate());
            schedule.setWeekDay(dto.getPlanDate().getDayOfWeek().getValue());
            hasChange = true;
        }

        if (!hasChange) {
            throw new BusinessException("请至少修改一项内容");
        }

        if (schedule.getStatus() == LEGACY_PENDING_DECISION) schedule.setStatus(STATUS_PENDING);
        schedule.setOperateType(OPERATE_TYPE_RESCHEDULE);
        schedule.setOperateReason(dto.getOperateReason());
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(CourseScheduleQueries.getCurrentUserId());

        log.info("[调课] 处理完成：scheduleId={}, 新时间={} {}, 新教室={}, 新教师={}",
                schedule.getId(), dto.getPlanDate(), dto.getStartTime(),
                dto.getClassroom(), dto.getTeacherId());
    }

    /** 取消课程：只改状态与操作留痕，不删除上课记录。 */
    void cancel(CourseSchedule schedule, CourseScheduleDTO dto) {
        requireOperationReason(dto);
        if (schedule.getStatus() == STATUS_CANCELLED) {
            throw new BusinessException("课程已取消，请勿重复操作");
        }

        schedule.setStatus(STATUS_CANCELLED);
        schedule.setOperateType(OPERATE_TYPE_CANCEL);
        schedule.setOperateReason(dto.getOperateReason());
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(CourseScheduleQueries.getCurrentUserId());

        log.info("[课程取消] 已更新，scheduleId={}", schedule.getId());
    }

    /**
     * 签到：只有已到上课日期的待上课课次可签到，签到时按名单生成上课记录。
     *
     * @throws BusinessException 状态或日期不满足时抛出
     */
    void start(CourseSchedule schedule, CourseScheduleDTO dto) {
        if (schedule.getStatus() != STATUS_PENDING) {
            throw new BusinessException("只有待上课状态才能签到");
        }

        schedule.setStatus(STATUS_STARTED);
        schedule.setOperateType(OPERATE_TYPE_START);
        schedule.setOperateReason(StringUtils.hasText(dto.getOperateReason()) ?
                dto.getOperateReason() : "签到上课");
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(CourseScheduleQueries.getCurrentUserId());

        if (schedule.getPlanDate() == null || schedule.getPlanDate().isAfter(LocalDate.now())) {
            throw new BusinessException("只有已到上课日期的课程可以签到");
        }
        generateClassRecords(schedule);
        db.update("""
                UPDATE t_class_record SET actual_start_time = ?
                WHERE schedule_id = ? AND tenant_id = ? AND deleted = 0 AND status = 1
                """, schedule.getOperateTime(), schedule.getId(), schedule.getTenantId());

        log.info("[签到] 处理完成：scheduleId={}, 课程={}", schedule.getId(), schedule.getCourseName());
    }

    /**
     * 下课：结算上课记录时长，并把排课置为已完成。
     *
     * <p>没有可结算的上课记录时补建一条再结算，避免漏记课时影响教师薪资。</p>
     */
    void complete(CourseSchedule schedule) {
        if (!Objects.equals(schedule.getStatus(), STATUS_STARTED)) {
            throw new BusinessException("请先签到，再确认下课");
        }
        if (schedule.getPlanDate() == null) throw new BusinessException("仅具体日期的课程可以确认下课");
        payroll.requireOpen(schedule.getTenantId(), schedule.getTeacherId(), schedule.getPlanDate());
        LocalDateTime now = LocalDateTime.now();
        int updated = db.update("""
                UPDATE t_class_record SET status = 2, actual_end_time = ?,
                    actual_duration = GREATEST(0, TIMESTAMPDIFF(MINUTE, actual_start_time, ?)),
                    operate_type = 'COMPLETE', operate_time = ?
                WHERE schedule_id = ? AND tenant_id = ? AND deleted = 0 AND status = 1
                """, now, now, now, schedule.getId(), schedule.getTenantId());
        if (updated == 0 && db.queryForObject("""
                SELECT COUNT(*) FROM t_class_record WHERE schedule_id = ? AND tenant_id = ? AND deleted = 0 AND status = 2
                """, Long.class, schedule.getId(), schedule.getTenantId()) == 0) {
            classRecordService.batchInsert(List.of(assembler.buildClassRecord(schedule, null)));
            db.update("""
                    UPDATE t_class_record SET status = 2, actual_end_time = ?, operate_type = 'COMPLETE', operate_time = ?
                    WHERE schedule_id = ? AND tenant_id = ? AND deleted = 0 AND status = 1
                    """, now, now, schedule.getId(), schedule.getTenantId());
        }
        schedule.setStatus(STATUS_COMPLETED);
        schedule.setOperateType("COMPLETE");
        schedule.setOperateTime(now);
        schedule.setOperateBy(CourseScheduleQueries.getCurrentUserId());
        log.info("[课程下课] 已更新，scheduleId={}, activeRecordsUpdated={}", schedule.getId(), updated);
    }

    /** 操作原因必填且不超过 200 字，入库前统一 strip。 */
    private void requireOperationReason(CourseScheduleDTO dto) {
        if (!StringUtils.hasText(dto.getOperateReason()) || dto.getOperateReason().strip().length() > 200) {
            throw new BusinessException("请填写操作原因，最多 200 字");
        }
        dto.setOperateReason(dto.getOperateReason().strip());
    }

    /** 本节课应到学生：班级成员加单独指定学生，去重并剔除 null。 */
    private Set<Long> planStudentIds(CourseSchedule schedule) {
        Set<Long> ids = schedule.getClassId() == null ? new LinkedHashSet<>()
                : new LinkedHashSet<>(studentService.getStudentIdsByClassId(schedule.getClassId()));
        if (schedule.getStudentId() != null && schedule.getStudentId() > 0) ids.add(schedule.getStudentId());
        ids.remove(null);
        return ids;
    }

    /**
     * 按名单生成上课记录，请假学生标记为请假状态。
     *
     * <p>名单为空时生成一条整班占位记录，保证课次仍有记录可结算。</p>
     */
    private void generateClassRecords(CourseSchedule schedule) {
        Set<Long> allStudentIds = planStudentIds(schedule);

        // 获取请假学生ID集合
        Set<Long> leaveIdSet = CourseScheduleAssembler.leaveStudentIds(schedule);

        List<ClassRecord> records = new ArrayList<>();
        for (Long studentId : allStudentIds) {
            ClassRecord record = assembler.buildClassRecord(schedule, studentId);
            if (leaveIdSet.contains(studentId)) record.setStatus(RECORD_STATUS_ABSENT);
            records.add(record);
        }
        if (records.isEmpty()) records.add(assembler.buildClassRecord(schedule, null));

        classRecordService.batchInsert(records);
        log.info("[上课记录] 为课程{}生成{}条记录，请假{}人",
                schedule.getId(), records.size(), leaveIdSet.size());
    }
}
