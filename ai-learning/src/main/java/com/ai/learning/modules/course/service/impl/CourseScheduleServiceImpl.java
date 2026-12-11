package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.service.ClassRecordService;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.course.service.CourseScheduleService;
import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ai.learning.modules.course.vo.CourseScheduleVO;
import com.ai.learning.modules.student.service.StudentService;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 执行排课、调课、请假和课次结算。事务内校验课程状态并锁定写入对象，
 * 查询结果由 CourseScheduleViews 批量组装显示字段。
 *
 * @author AI Learning
 * @since 2026-07-06
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseScheduleServiceImpl implements CourseScheduleService {

    // ==================== 常量定义 ====================
    private static final String OPERATE_TYPE_LEAVE = "LEAVE";
    private static final String OPERATE_TYPE_RESCHEDULE = "RESCHEDULE";//重新安排
    private static final String OPERATE_TYPE_CANCEL = "CANCEL";
    private static final String OPERATE_TYPE_START = "START";

    private static final int STATUS_PENDING = 0;      // 待上课
    private static final int STATUS_STARTED = 1;      // 已签到
    private static final int STATUS_CANCELLED = 2;    // 已取消
    private static final int STATUS_COMPLETED = 4;
    private static final int LEGACY_PENDING_DECISION = 3; // 旧数据只能调课或取消

    private static final int RECORD_STATUS_NORMAL = 1; // 上课记录-正常

    // ==================== 依赖注入 ====================
    private final CourseScheduleMapper scheduleMapper;
    private final CourseScheduleViews views;
    private final UserMapper userMapper;
    private final StudentService studentService;
    private final ClassRecordService classRecordService;
    private final ScheduleConflicts conflicts;
    private final StaffAccess staffAccess;
    private final JdbcTemplate db;
    private final com.ai.learning.modules.course.service.MonthlyTeachingPayroll payroll;

    // ==================== 课程计划查询 ====================

    @Override
    public PageResult<CourseScheduleVO> planPageQuery(Integer pageNum, Integer pageSize,
                                                      Long classId, String startDate, String endDate, Integer status, String teacherName, Long teacherId) {
        Long teacherScope = teacherScheduleScope();
        LocalDate from = parseDate(startDate);
        LocalDate to = parseDate(endDate);
        if ((StringUtils.hasText(startDate) && from == null) || (StringUtils.hasText(endDate) && to == null)
                || (from != null && to != null && from.isAfter(to))) {
            throw new BusinessException("请选择有效的课程日期范围");
        }
        LambdaQueryWrapper<CourseSchedule> wrapper = new LambdaQueryWrapper<CourseSchedule>()
                .eq(staffAccess.readTenant() != null, CourseSchedule::getTenantId, staffAccess.readTenant())
                .eq(teacherScope != null, CourseSchedule::getTeacherId, teacherScope)
                .eq(teacherId != null, CourseSchedule::getTeacherId, teacherId)
                .eq(classId != null, CourseSchedule::getClassId, classId)
                .eq(status != null, CourseSchedule::getStatus, status)
                .isNotNull(CourseSchedule::getPlanDate)
                .ge(from != null, CourseSchedule::getPlanDate, from)
                .le(to != null, CourseSchedule::getPlanDate, to)
                .orderByAsc(CourseSchedule::getPlanDate, CourseSchedule::getStartTime, CourseSchedule::getId);

        List<Long> teacherIds = queryUserIdsByName(teacherName == null ? null : teacherName.strip(), "TEACHER");
        if (teacherIds != null) {
            if (teacherIds.isEmpty()) return emptyPageResult();
            wrapper.in(CourseSchedule::getTeacherId, teacherIds);
        }

        Page<CourseSchedule> page = new Page<>(Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)));
        Page<CourseSchedule> result = scheduleMapper.selectPage(page, wrapper);
        log.info("[课程计划] 查询班级{}课程计划，共{}条", classId, result.getTotal());

        return views.buildPlanPageResult(result, planRosters(result.getRecords()));
    }

    @Override
    public PageResult<CourseScheduleVO> pageQuery(Integer pageNum, Integer pageSize,
                                                  String studentName, String teacherName,
                                                  Integer weekDay, Integer status) {
        staffAccess.requireAdmin();
        List<Long> studentIds = queryUserIdsByName(studentName, "STUDENT");
        if (studentIds != null && studentIds.isEmpty()) {
            return emptyPageResult();
        }

        List<Long> teacherIds = queryUserIdsByName(teacherName, "TEACHER");
        if (teacherIds != null && teacherIds.isEmpty()) {
            return emptyPageResult();
        }

        LambdaQueryWrapper<CourseSchedule> wrapper = new LambdaQueryWrapper<CourseSchedule>()
                .eq(staffAccess.readTenant() != null, CourseSchedule::getTenantId, staffAccess.readTenant())
                .in(studentIds != null, CourseSchedule::getStudentId, studentIds)
                .in(teacherIds != null, CourseSchedule::getTeacherId, teacherIds)
                .eq(weekDay != null, CourseSchedule::getWeekDay, weekDay)
                .eq(status != null, CourseSchedule::getStatus, status)
                .orderByAsc(CourseSchedule::getWeekDay, CourseSchedule::getStartTime);

        Page<CourseSchedule> page = new Page<>(pageNum, pageSize);
        Page<CourseSchedule> result = scheduleMapper.selectPage(page, wrapper);

        return views.buildPageResult(result);
    }

    @Override
    public CourseScheduleVO getDetail(Long id) {
        Long teacherScope = teacherScheduleScope();
        CourseSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null || staffAccess.readTenant() != null && !staffAccess.readTenant().equals(schedule.getTenantId())
                || teacherScope != null && !teacherScope.equals(schedule.getTeacherId())) {
            throw new BusinessException("排课不存在或不在查看范围");
        }
        return views.buildDetailVO(schedule);
    }

    @Override
    public List<PlanStudent> planStudents(Long id) {
        Long teacher = teacherScheduleScope();
        CourseSchedule schedule = getScheduleOrThrow(id);
        Long tenant = staffAccess.readTenant();
        if ((tenant != null && !tenant.equals(schedule.getTenantId()))
                || (teacher != null && !teacher.equals(schedule.getTeacherId()))) {
            throw new BusinessException("排课不存在或不在查看范围");
        }
        Map<Long, String> roster = planRosters(List.of(schedule)).getOrDefault(id, Map.of());
        Set<Long> onLeave = getLeaveStudentIdSet(schedule);
        return roster.entrySet().stream().map(student -> new PlanStudent(student.getKey().toString(),
                student.getValue(), true, onLeave.contains(student.getKey()))).toList();
    }

    private Map<Long, Map<Long, String>> planRosters(List<CourseSchedule> plans) {
        if (plans.isEmpty()) return Map.of();
        var query = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
        return query.query("""
                SELECT r.schedule_id, r.student_id,
                       COALESCE(NULLIF(r.student_name, ''), u.user_name, '姓名未找到') AS student_name
                FROM (
                    SELECT s.id AS schedule_id, s.tenant_id, r.student_id, r.student_name
                    FROM t_course_schedule s JOIN t_class_record r
                      ON r.schedule_id = s.id AND r.tenant_id <=> s.tenant_id AND r.deleted = 0
                    WHERE s.id IN (:ids) AND s.status IN (1, 4) AND r.student_id > 0
                    UNION ALL
                    SELECT s.id, s.tenant_id, u.id, NULL
                    FROM t_course_schedule s JOIN t_user u ON u.tenant_id <=> s.tenant_id
                        AND FIND_IN_SET(u.id, REPLACE(s.leave_student_ids, ' ', '')) > 0
                    WHERE s.id IN (:ids) AND s.status IN (1, 4)
                    UNION ALL
                    SELECT s.id, s.tenant_id, c.user_id, NULL
                    FROM t_course_schedule s JOIN t_class_user c
                      ON c.class_id = s.class_id AND c.tenant_id <=> s.tenant_id
                    WHERE s.id IN (:ids) AND s.status NOT IN (1, 4)
                      AND c.status = 1 AND c.role_type = 'STUDENT' AND c.user_id > 0
                    UNION ALL
                    SELECT s.id, s.tenant_id, s.student_id, NULL
                    FROM t_course_schedule s WHERE s.id IN (:ids) AND s.status NOT IN (1, 4) AND s.student_id > 0
                ) r LEFT JOIN t_user u ON u.id = r.student_id AND u.tenant_id <=> r.tenant_id
                ORDER BY (NULLIF(r.student_name, '') IS NULL), student_name, r.student_id
                """, Map.of("ids", plans.stream().map(CourseSchedule::getId).toList()), rs -> {
            Map<Long, Map<Long, String>> result = new HashMap<>();
            while (rs.next()) {
                result.computeIfAbsent(rs.getLong("schedule_id"), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(rs.getLong("student_id"), rs.getString("student_name"));
            }
            return result;
        });
    }

    @Override
    public List<PlanTeacherOption> planTeacherOptions() {
        staffAccess.requireAdmin();
        Long tenant = staffAccess.readTenant();
        return db.query("""
                SELECT u.id, u.user_name, t.tenant_name
                FROM t_user u LEFT JOIN t_tenant t ON t.id = u.tenant_id AND t.deleted = 0
                WHERE u.role = 'TEACHER' AND u.deleted = 0 AND (? IS NULL OR u.tenant_id = ?)
                ORDER BY u.user_name, t.tenant_name, u.id
                """, (rs, row) -> new PlanTeacherOption(rs.getString("id"), rs.getString("user_name"),
                rs.getString("tenant_name")), tenant, tenant);
    }

    @Override
    public List<TeacherOption> planTeachers(Long id) {
        staffAccess.requireAdmin();
        CourseSchedule schedule = getScheduleOrThrow(id);
        Long tenant = staffAccess.targetTenant(schedule.getTenantId());
        return db.query("""
                SELECT id, user_name FROM t_user
                WHERE tenant_id = ? AND role = 'TEACHER' AND status = 1 AND deleted = 0
                ORDER BY user_name, id
                """, (rs, row) -> new TeacherOption(rs.getString("id"), rs.getString("user_name")), tenant);
    }

    private Long teacherScheduleScope() {
        if (staffAccess.isAdmin()) return null;
        Long user = getCurrentUserId();
        if (!"TEACHER".equals(TenantContext.getTenantName()) || user == null) {
            throw new BusinessException("请通过我的课表查看个人课程");
        }
        return user;
    }

    // ==================== 排课管理 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void add(CourseScheduleDTO dto) {
        staffAccess.requireAdmin();
        CourseSchedule entity = buildEntity(dto);
        conflicts.lockTenant(entity.getTenantId());
        validateParticipants(entity);
        entity.setStatus(STATUS_PENDING);
        conflicts.check(entity);
        scheduleMapper.insert(entity);
        log.info("[排课] 新增成功：课程={}, 学生={}, 教师={}",
                dto.getCourseName(), dto.getStudentId(), dto.getTeacherId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(CourseScheduleDTO dto) {
        CourseSchedule schedule = lockSchedule(dto.getId());

        String operateType = dto.getOperateType();
        boolean teacherAction = "START".equals(operateType) || "COMPLETE".equals(operateType);
        if (!teacherAction || staffAccess.isAdmin()) staffAccess.requireAdmin();
        else if (!"TEACHER".equals(TenantContext.getTenantName()) || !Objects.equals(schedule.getTeacherId(), getCurrentUserId())) {
            throw new BusinessException("只有本课程的任课教师可以确认上课");
        }
        if (schedule.getStatus() == STATUS_COMPLETED) {
            if ("COMPLETE".equals(operateType)) return;
            throw new BusinessException("已完成课程不能修改");
        }
        if (Objects.equals(schedule.getStatus(), STATUS_STARTED)
                && !("COMPLETE".equals(operateType) || OPERATE_TYPE_LEAVE.equals(operateType))) {
            throw new BusinessException("课程已签到，只能确认下课或登记请假");
        }
        if (Objects.equals(schedule.getStatus(), LEGACY_PENDING_DECISION)
                && !(OPERATE_TYPE_RESCHEDULE.equals(operateType) || OPERATE_TYPE_CANCEL.equals(operateType))) {
            throw new BusinessException("请先调课或取消课程");
        }
        if (StringUtils.hasText(operateType)) {
            executeOperation(schedule, dto, operateType);
        } else {
            // 普通编辑
            updateBasicInfo(schedule, dto);
        }

        if (!StringUtils.hasText(operateType) || OPERATE_TYPE_RESCHEDULE.equals(operateType)) {
            validateParticipants(schedule);
            conflicts.check(schedule);
        }
        scheduleMapper.updateById(schedule);
        log.info("[排课] 更新成功：id={}, operateType={}", schedule.getId(), operateType);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestStudentLeave(Long scheduleId, String reason) {
        if (!"STUDENT".equals(TenantContext.getTenantName())) throw new BusinessException("仅学生可申请本人请假");
        if (!StringUtils.hasText(reason) || reason.strip().length() > 200)
            throw new BusinessException("请填写请假事由，最多 200 字");
        CourseSchedule schedule = lockSchedule(scheduleId);
        validateStatusForLeave(schedule);
        if (schedule.getPlanDate() == null || (schedule.getStatus() == STATUS_PENDING &&
                schedule.getPlanDate().isBefore(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")))))
            throw new BusinessException("只能为尚未结束的具体课次请假");
        Long student = getCurrentUserId();
        if (getLeaveStudentIdSet(schedule).contains(student)) {
            log.info("[课程请假] 重复申请，scheduleId={}, studentId={}", scheduleId, student);
            return;
        }
        var leave = new CourseScheduleDTO();
        leave.setLeaveStudentIds(student.toString());
        leave.setOperateReason(reason.strip());
        handleLeave(schedule, leave);
        scheduleMapper.updateById(schedule);
        log.info("[课程请假] 已写入申请，scheduleId={}, studentId={}", scheduleId, student);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        staffAccess.requireAdmin();
        CourseSchedule schedule = lockSchedule(id);
        if (schedule.getStatus() == STATUS_COMPLETED
                || schedule.getStatus() == STATUS_STARTED) {
            throw new BusinessException("不能删除已签到或已完成的课程");
        }
        scheduleMapper.deleteById(id);
        log.info("[排课删除] 已执行，scheduleId={}, previousStatus={}", id, schedule.getStatus());
    }

    @Override
    public void removeById(Long id) {
        delete(id);
    }

    @Override
    public CourseSchedule getById(Long id) {
        return scheduleMapper.selectById(id);
    }

    // ==================== 核心操作方法 ====================

    /**
     * 执行特定操作（根据操作类型分发）
     */
    private void executeOperation(CourseSchedule schedule, CourseScheduleDTO dto, String operateType) {
        switch (operateType) {
            case OPERATE_TYPE_LEAVE:
                handleLeave(schedule, dto);
                break;
            case OPERATE_TYPE_RESCHEDULE:
                handleReschedule(schedule, dto);
                break;
            case OPERATE_TYPE_CANCEL:
                handleCancel(schedule, dto);
                break;
            case OPERATE_TYPE_START:
                handleStart(schedule, dto);
                break;
            case "COMPLETE":
                handleComplete(schedule);
                break;
            default:
                throw new BusinessException("不支持的课程操作");
        }
    }

    /**
     * 处理学生请假
     */
    private void handleLeave(CourseSchedule schedule, CourseScheduleDTO dto) {
        validateStatusForLeave(schedule);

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
        Set<Long> eligible = started ? planRosters(List.of(schedule)).getOrDefault(schedule.getId(), Map.of()).keySet()
                : planStudentIds(schedule);
        Set<Long> previous = getLeaveStudentIdSet(schedule);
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
        schedule.setOperateBy(getCurrentUserId());

        if (started) {
            classRecordService.updateAbsentStatus(schedule.getId(), selected);
            if (!removed.isEmpty()) {
                var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
                jdbc.update("""
                        UPDATE t_class_record SET status = 1
                        WHERE schedule_id = :schedule AND tenant_id = :tenant AND deleted = 0
                          AND status = 4 AND student_id IN (:students)
                        """, Map.of("schedule", schedule.getId(), "tenant", schedule.getTenantId(), "students", removed));
            }
        }
    }

    /**
     * 处理调课
     */
    private void handleReschedule(CourseSchedule schedule, CourseScheduleDTO dto) {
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
        schedule.setOperateBy(getCurrentUserId());

        log.info("[调课] 处理完成：scheduleId={}, 新时间={} {}, 新教室={}, 新教师={}",
                schedule.getId(), dto.getPlanDate(), dto.getStartTime(),
                dto.getClassroom(), dto.getTeacherId());
    }

    private Long getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Long id ? id : null;
    }

    /**
     * 处理取消课程
     */
    private void requireOperationReason(CourseScheduleDTO dto) {
        if (!StringUtils.hasText(dto.getOperateReason()) || dto.getOperateReason().strip().length() > 200) {
            throw new BusinessException("请填写操作原因，最多 200 字");
        }
        dto.setOperateReason(dto.getOperateReason().strip());
    }

    private void handleCancel(CourseSchedule schedule, CourseScheduleDTO dto) {
        requireOperationReason(dto);
        if (schedule.getStatus() == STATUS_CANCELLED) {
            throw new BusinessException("课程已取消，请勿重复操作");
        }

        schedule.setStatus(STATUS_CANCELLED);
        schedule.setOperateType(OPERATE_TYPE_CANCEL);
        schedule.setOperateReason(dto.getOperateReason());
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(getCurrentUserId());

        log.info("[课程取消] 已更新，scheduleId={}", schedule.getId());
    }

    /**
     * 处理签到上课
     */
    private void handleStart(CourseSchedule schedule, CourseScheduleDTO dto) {
        if (schedule.getStatus() != STATUS_PENDING) {
            throw new BusinessException("只有待上课状态才能签到");
        }

        schedule.setStatus(STATUS_STARTED);
        schedule.setOperateType(OPERATE_TYPE_START);
        schedule.setOperateReason(StringUtils.hasText(dto.getOperateReason()) ?
                dto.getOperateReason() : "签到上课");
        schedule.setOperateTime(LocalDateTime.now());
        schedule.setOperateBy(getCurrentUserId());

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

    private void handleComplete(CourseSchedule schedule) {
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
            classRecordService.batchInsert(List.of(buildClassRecord(schedule, null)));
            db.update("""
                    UPDATE t_class_record SET status = 2, actual_end_time = ?, operate_type = 'COMPLETE', operate_time = ?
                    WHERE schedule_id = ? AND tenant_id = ? AND deleted = 0 AND status = 1
                    """, now, now, schedule.getId(), schedule.getTenantId());
        }
        schedule.setStatus(STATUS_COMPLETED);
        schedule.setOperateType("COMPLETE");
        schedule.setOperateTime(now);
        schedule.setOperateBy(getCurrentUserId());
        log.info("[课程下课] 已更新，scheduleId={}, activeRecordsUpdated={}", schedule.getId(), updated);
    }

    private CourseSchedule lockSchedule(Long id) {
        CourseSchedule current = getScheduleOrThrow(id);
        Long tenant = staffAccess.targetTenant(current.getTenantId());
        conflicts.lockTenant(tenant);
        CourseSchedule locked = scheduleMapper.selectOne(new LambdaQueryWrapper<CourseSchedule>()
                .eq(CourseSchedule::getId, id).eq(CourseSchedule::getTenantId, tenant).last("FOR UPDATE"));
        if (locked == null) throw new BusinessException("课程计划不存在");
        return locked;
    }

    private void validateParticipants(CourseSchedule schedule) {
        User teacher = staffAccess.account(schedule.getTeacherId(), "TEACHER");
        if (!Objects.equals(schedule.getTenantId(), teacher.getTenantId())) {
            throw new BusinessException("任课教师须属于课程所在机构");
        }
        if (schedule.getStudentId() != null && schedule.getStudentId() > 0) {
            User student = staffAccess.account(schedule.getStudentId(), "STUDENT");
            if (!Objects.equals(schedule.getTenantId(), student.getTenantId())) {
                throw new BusinessException("学生须属于课程所在机构");
            }
        }
        if (schedule.getClassId() != null && db.queryForList("""
                SELECT id FROM t_class WHERE id = ? AND tenant_id = ? AND deleted = 0
                """, Long.class, schedule.getClassId(), schedule.getTenantId()).isEmpty()) {
            throw new BusinessException("班级不存在或不属于当前机构");
        }
    }

    /**
     * 生成上课记录
     */
    private Set<Long> planStudentIds(CourseSchedule schedule) {
        Set<Long> ids = schedule.getClassId() == null ? new LinkedHashSet<>()
                : new LinkedHashSet<>(studentService.getStudentIdsByClassId(schedule.getClassId()));
        if (schedule.getStudentId() != null && schedule.getStudentId() > 0) ids.add(schedule.getStudentId());
        ids.remove(null);
        return ids;
    }

    private void generateClassRecords(CourseSchedule schedule) {
        Set<Long> allStudentIds = planStudentIds(schedule);

        // 获取请假学生ID集合
        Set<Long> leaveIdSet = getLeaveStudentIdSet(schedule);

        List<ClassRecord> records = new ArrayList<>();
        for (Long studentId : allStudentIds) {
            ClassRecord record = buildClassRecord(schedule, studentId);
            if (leaveIdSet.contains(studentId)) record.setStatus(4);
            records.add(record);
        }
        if (records.isEmpty()) records.add(buildClassRecord(schedule, null));

        classRecordService.batchInsert(records);
        log.info("[上课记录] 为课程{}生成{}条记录，请假{}人",
                schedule.getId(), records.size(), leaveIdSet.size());
    }

    /**
     * 更新基本信息（普通编辑）
     */
    private void updateBasicInfo(CourseSchedule schedule, CourseScheduleDTO dto) {
        if (dto.getTeacherId() != null) {
            schedule.setTeacherId(dto.getTeacherId());
        }
        if (dto.getClassId() != null) {
            schedule.setClassId(dto.getClassId());
        }
        if (dto.getStudentId() != null) schedule.setStudentId(dto.getStudentId());
        if (StringUtils.hasText(dto.getCourseName())) {
            schedule.setCourseName(dto.getCourseName());
        }
        if (StringUtils.hasText(dto.getCourseType())) {
            schedule.setCourseType(dto.getCourseType());
        }
        if (dto.getWeekDay() != null) {
            schedule.setWeekDay(dto.getWeekDay());
        }
        if (StringUtils.hasText(dto.getStartTime())) {
            schedule.setStartTime(dto.getStartTime());
        }
        if (StringUtils.hasText(dto.getEndTime())) {
            schedule.setEndTime(dto.getEndTime());
        }
        if (dto.getHourlyRate() != null) {
            schedule.setHourlyRate(dto.getHourlyRate());
        }
        if (StringUtils.hasText(dto.getClassroom())) {
            schedule.setClassroom(dto.getClassroom());
        }
        if (dto.getPlanDate() != null) {
            schedule.setPlanDate(dto.getPlanDate());
        }
        if (StringUtils.hasText(dto.getStartDate())) schedule.setStartDate(parseDate(dto.getStartDate()));
        if (StringUtils.hasText(dto.getEndDate())) schedule.setEndDate(parseDate(dto.getEndDate()));
    }

    // ==================== 辅助方法 ====================

    /**
     * 获取请假学生ID集合
     */
    private Set<Long> getLeaveStudentIdSet(CourseSchedule schedule) {
        Set<Long> leaveIdSet = new HashSet<>();
        if (StringUtils.hasText(schedule.getLeaveStudentIds())) {
            for (String value : schedule.getLeaveStudentIds().split(",")) {
                try {
                    long id = Long.parseLong(value.strip());
                    if (id > 0) leaveIdSet.add(id);
                } catch (NumberFormatException ignored) {
                    // Ignore malformed identifiers in historical rows.
                }
            }
        }
        return leaveIdSet;
    }

    /**
     * 校验请假状态
     */
    private void validateStatusForLeave(CourseSchedule schedule) {
        if (schedule.getStatus() != STATUS_PENDING && schedule.getStatus() != STATUS_STARTED) {
            throw new BusinessException("当前课程状态无法请假");
        }
    }

    /**
     * 获取课程计划，不存在则抛出异常
     */
    private CourseSchedule getScheduleOrThrow(Long id) {
        CourseSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null) {
            throw new BusinessException("课程计划不存在");
        }
        return schedule;
    }

    /**
     * 构建上课记录实体
     */
    private ClassRecord buildClassRecord(CourseSchedule schedule, Long studentId) {
        ClassRecord record = new ClassRecord();
        record.setScheduleId(schedule.getId());
        record.setStudentId(studentId);
        record.setTeacherId(schedule.getTeacherId());
        record.setClassId(schedule.getClassId());
        record.setCourseName(schedule.getCourseName());

        // 设置日期、时间
        record.setCourseDate(schedule.getPlanDate());
        record.setPlanDate(schedule.getPlanDate());
        record.setStartTime(schedule.getStartTime());
        record.setEndTime(schedule.getEndTime());
        record.setWeekDay(schedule.getWeekDay());
        record.setHourlyRate(schedule.getHourlyRate());

        // 查询并设置学生姓名
        User student = studentId == null ? null : userMapper.selectById(studentId);
        record.setStudentName(student != null ? student.getUserName() : null);

        // 查询并设置教师姓名
        User teacher = userMapper.selectById(schedule.getTeacherId());
        // teacherName 字段在 ClassRecord 实体中还没有的话，可以在 VO 层返回，或加字段
        // 如果实体有 teacherName，直接 set；否则需要在返回 VO 时拼接
        // 这里假设实体增加了 teacherName 字段，或者暂时不管，由 VO 层处理

        // 默认值
        record.setPerformance("良好");         // 初始表现
        record.setHomeworkDone(0);            // 未完成
        record.setStatus(RECORD_STATUS_NORMAL);

        // 以下字段生成时留空，后续编辑填写
        record.setTeachingSummary(null);
        record.setHomeworkAssigned(null);
        record.setTeacherRemark(null);

        record.setCreatedAt(LocalDateTime.now());
        record.setTenantId(schedule.getTenantId());
        return record;
    }
    /**
     * 解析日期字符串
     */
    private LocalDate parseDate(String date) {
        if (!StringUtils.hasText(date)) {
            return null;
        }
        try {
            return LocalDate.parse(date);
        } catch (Exception e) {
            log.warn("[日期解析] 解析失败：{}", date);
            return null;
        }
    }

    /**
     * 根据姓名查询用户ID列表
     */
    private List<Long> queryUserIdsByName(String name, String role) {
        if (!StringUtils.hasText(name)) {
            return null;
        }
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                        .like(User::getUserName, name)
                        .eq(User::getRole, role))
                .stream()
                .map(User::getId)
                .collect(Collectors.toList());
    }

    /**
     * 获取空分页结果
     */
    private PageResult<CourseScheduleVO> emptyPageResult() {
        PageResult<CourseScheduleVO> result = new PageResult<>();
        result.setRecords(Collections.emptyList());
        result.setTotal(0L);
        return result;
    }

    /**
     * 构建实体
     */
    private CourseSchedule buildEntity(CourseScheduleDTO dto) {
        CourseSchedule schedule = new CourseSchedule();
        schedule.setStudentId(dto.getStudentId());
        schedule.setTeacherId(dto.getTeacherId());
        schedule.setClassId(dto.getClassId());
        schedule.setCourseName(dto.getCourseName());
        schedule.setCourseType(StringUtils.hasText(dto.getCourseType()) ? dto.getCourseType() : "一对一");
        schedule.setWeekDay(dto.getWeekDay());
        schedule.setStartTime(dto.getStartTime());
        schedule.setEndTime(dto.getEndTime());
        schedule.setHourlyRate(dto.getHourlyRate() != null ? dto.getHourlyRate() : BigDecimal.ZERO);
        schedule.setClassroom(dto.getClassroom());
        schedule.setPlanDate(dto.getPlanDate());
        schedule.setStartDate(StringUtils.hasText(dto.getStartDate()) ? LocalDate.parse(dto.getStartDate()) : null);
        schedule.setEndDate(StringUtils.hasText(dto.getEndDate()) ? LocalDate.parse(dto.getEndDate()) : null);
        schedule.setStatus(dto.getStatus() != null ? dto.getStatus() : STATUS_PENDING);
        schedule.setTenantId(staffAccess.targetTenant(TenantContext.isPlatformAdmin()
                ? staffAccess.account(dto.getTeacherId(), "TEACHER").getTenantId() : null));
        return schedule;
    }

}
