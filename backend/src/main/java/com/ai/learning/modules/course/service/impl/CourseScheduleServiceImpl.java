package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.course.service.CourseScheduleService;
import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.ai.learning.modules.course.vo.CourseScheduleVO;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.modules.user.entity.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.LEGACY_PENDING_DECISION;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.OPERATE_TYPE_LEAVE;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.OPERATE_TYPE_RESCHEDULE;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.OPERATE_TYPE_CANCEL;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.STATUS_COMPLETED;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.STATUS_PENDING;
import static com.ai.learning.modules.course.service.impl.CourseScheduleOperations.STATUS_STARTED;

/**
 * 排课服务入口：负责权限校验、事务编排与并发锁定。
 *
 * <p>拆分说明：只读查询在 {@link CourseScheduleQueries}，实体装配在
 * {@link CourseScheduleAssembler}，状态流转在 {@link CourseScheduleOperations}。
 * 本类保留全部 {@code @Transactional} 方法，因此事务边界与原实现一致。</p>
 *
 * @author AI Learning
 * @since 2026-07-06
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseScheduleServiceImpl implements CourseScheduleService {

    // ==================== 依赖注入 ====================
    private final CourseScheduleMapper scheduleMapper;
    private final ScheduleConflicts conflicts;
    private final StaffAccess staffAccess;
    private final JdbcTemplate db;
    private final CourseScheduleQueries queries;
    private final CourseScheduleAssembler assembler;
    private final CourseScheduleOperations operations;

    // ==================== 查询（委托只读层） ====================

    /** 委托只读层：日期解析、教师范围收窄与名单批量装配都在 {@link CourseScheduleQueries} 内完成。 */
    @Override
    public PageResult<CourseScheduleVO> planPageQuery(Integer pageNum, Integer pageSize,
                                                      Long classId, String startDate, String endDate, Integer status,
                                                      String teacherName, Long teacherId) {
        return queries.planPageQuery(pageNum, pageSize, classId, startDate, endDate, status, teacherName, teacherId);
    }

    /** 委托只读层，管理员校验由 {@link CourseScheduleQueries} 抛业务异常。 */
    @Override
    public PageResult<CourseScheduleVO> pageQuery(Integer pageNum, Integer pageSize,
                                                  String studentName, String teacherName,
                                                  Integer weekDay, Integer status) {
        return queries.pageQuery(pageNum, pageSize, studentName, teacherName, weekDay, status);
    }

    /** 委托只读层，租户与教师可见范围在查询层统一校验。 */
    @Override
    public CourseScheduleVO getDetail(Long id) {
        return queries.getDetail(id);
    }

    /** 委托只读层，名单以实际上课记录为准并附带请假标记。 */
    @Override
    public List<PlanStudent> planStudents(Long id) {
        return queries.planStudents(id);
    }

    /** 委托只读层，仅管理员可取到全量教师。 */
    @Override
    public List<PlanTeacherOption> planTeacherOptions() {
        return queries.planTeacherOptions();
    }

    /** 委托只读层，返回该课次所属机构内的可选任课教师。 */
    @Override
    public List<TeacherOption> planTeachers(Long id) {
        return queries.planTeachers(id);
    }

    // ==================== 排课写入 ====================

    /**
     * 新增排课：管理员校验 → 加锁 → 参与方归属校验 → 冲突校验 → 落库。
     *
     * <p>状态强制为 0（待上课），请求体中的 status 会被忽略。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void add(CourseScheduleDTO dto) {
        staffAccess.requireAdmin();
        CourseSchedule entity = assembler.buildEntity(dto);
        conflicts.lockTenant(entity.getTenantId());
        validateParticipants(entity);
        entity.setStatus(STATUS_PENDING);
        conflicts.check(entity);
        scheduleMapper.insert(entity);
        log.info("[排课] 新增成功：课程={}, 学生={}, 教师={}",
                dto.getCourseName(), dto.getStudentId(), dto.getTeacherId());
    }

    /**
     * 更新排课：带 operateType 时走状态流转，不带时走普通编辑。
     *
     * <p>状态守卫按「已完成 → 已签到 → 旧待定」顺序判断，保证任何操作都不会
     * 把课程从不可逆状态拉回；教师只能对自己课程执行签到/下课。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(CourseScheduleDTO dto) {
        CourseSchedule schedule = lockSchedule(dto.getId());

        String operateType = dto.getOperateType();
        boolean teacherAction = "START".equals(operateType) || "COMPLETE".equals(operateType);
        if (!teacherAction || staffAccess.isAdmin()) staffAccess.requireAdmin();
        else if (!"TEACHER".equals(TenantContext.getTenantName())
                || !Objects.equals(schedule.getTeacherId(), CourseScheduleQueries.getCurrentUserId())) {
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
            operations.execute(schedule, dto, operateType);
        } else {
            // 普通编辑
            assembler.updateBasicInfo(schedule, dto);
        }

        if (!StringUtils.hasText(operateType) || OPERATE_TYPE_RESCHEDULE.equals(operateType)) {
            validateParticipants(schedule);
            conflicts.check(schedule);
        }
        scheduleMapper.updateById(schedule);
        log.info("[排课] 更新成功：id={}, operateType={}", schedule.getId(), operateType);
    }

    /**
     * 学生本人申请请假：只允许给尚未结束的具体课次提交，重复申请直接幂等返回。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestStudentLeave(Long scheduleId, String reason) {
        if (!"STUDENT".equals(TenantContext.getTenantName())) throw new BusinessException("仅学生可申请本人请假");
        if (!StringUtils.hasText(reason) || reason.strip().length() > 200)
            throw new BusinessException("请填写请假事由，最多 200 字");
        CourseSchedule schedule = lockSchedule(scheduleId);
        CourseScheduleAssembler.validateStatusForLeave(schedule);
        if (schedule.getPlanDate() == null || (schedule.getStatus() == STATUS_PENDING &&
                schedule.getPlanDate().isBefore(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")))))
            throw new BusinessException("只能为尚未结束的具体课次请假");
        Long student = CourseScheduleQueries.getCurrentUserId();
        if (CourseScheduleAssembler.leaveStudentIds(schedule).contains(student)) {
            log.info("[课程请假] 重复申请，scheduleId={}, studentId={}", scheduleId, student);
            return;
        }
        var leave = new CourseScheduleDTO();
        leave.setLeaveStudentIds(student.toString());
        leave.setOperateReason(reason.strip());
        operations.leave(schedule, leave);
        scheduleMapper.updateById(schedule);
        log.info("[课程请假] 已写入申请，scheduleId={}, studentId={}", scheduleId, student);
    }

    /** 删除排课：已签到或已完成的课次不允许删除，避免课时与薪资记录断链。 */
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

    /** 删除别名，直接复用 {@link #delete(Long)} 的权限与状态守卫，不做额外处理。 */
    @Override
    public void removeById(Long id) {
        delete(id);
    }

    /**
     * 直接读取排课原始记录，不加租户锁也不校验可见范围。
     *
     * <p>仅供本类内部与受信任的服务调用，对外请使用 {@link #getDetail(Long)}。</p>
     */
    @Override
    public CourseSchedule getById(Long id) {
        return scheduleMapper.selectById(id);
    }

    /**
     * 加锁读取排课：先按租户分布式锁串行化，再 SELECT ... FOR UPDATE，
     * 保证并发调课/请假时状态判断不被穿透。
     */
    private CourseSchedule lockSchedule(Long id) {
        CourseSchedule current = queries.getScheduleOrThrow(id);
        Long tenant = staffAccess.targetTenant(current.getTenantId());
        conflicts.lockTenant(tenant);
        CourseSchedule locked = scheduleMapper.selectOne(new LambdaQueryWrapper<CourseSchedule>()
                .eq(CourseSchedule::getId, id).eq(CourseSchedule::getTenantId, tenant).last("FOR UPDATE"));
        if (locked == null) throw new BusinessException("课程计划不存在");
        return locked;
    }

    /**
     * 校验教师、学生与班级是否都属于课程所在机构。
     *
     * @throws BusinessException 任一方跨机构或班级不存在时抛出
     */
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
}
