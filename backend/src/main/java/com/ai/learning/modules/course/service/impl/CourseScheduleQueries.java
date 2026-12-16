package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.course.service.CourseScheduleService.PlanStudent;
import com.ai.learning.modules.course.service.CourseScheduleService.PlanTeacherOption;
import com.ai.learning.modules.course.service.CourseScheduleService.TeacherOption;
import com.ai.learning.modules.course.vo.CourseScheduleVO;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 排课的只读查询层：分页、详情、名单与教师选项。
 *
 * <p>从 {@link CourseScheduleServiceImpl} 拆出。这些方法全部只读，
 * 不参与事务，也不修改课程状态；写入与状态流转仍留在 ServiceImpl 内，
 * 以保证 {@code @Transactional} 边界完全不变。</p>
 *
 * <p>数据范围：管理员可跨机构读取，教师只能读自己的课（{@link #teacherScheduleScope()}）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CourseScheduleQueries {

    private final CourseScheduleMapper scheduleMapper;
    private final CourseScheduleViews views;
    private final UserMapper userMapper;
    private final StaffAccess staffAccess;
    private final JdbcTemplate db;

    /**
     * 课程计划分页（计划页专用）。
     *
     * @param startDate 起始日期字符串，格式 yyyy-MM-dd，非法时按未传处理
     * @param endDate   结束日期字符串，格式 yyyy-MM-dd，且不得早于起始日
     * @param teacherId 指定教师，教师角色会被自身范围覆盖
     * @throws BusinessException 日期非法时抛出
     */
    PageResult<CourseScheduleVO> planPageQuery(Integer pageNum, Integer pageSize, Long classId,
                                               String startDate, String endDate, Integer status,
                                               String teacherName, Long teacherId) {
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
            if (teacherIds.isEmpty()) return views.emptyPageResult();
            wrapper.in(CourseSchedule::getTeacherId, teacherIds);
        }

        Page<CourseSchedule> page = new Page<>(Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)));
        Page<CourseSchedule> result = scheduleMapper.selectPage(page, wrapper);
        log.info("[课程计划] 查询班级{}课程计划，共{}条", classId, result.getTotal());

        return views.buildPlanPageResult(result, planRosters(result.getRecords()));
    }

    /**
     * 课表分页（管理员视角，按学生/教师姓名、星期与状态筛选）。
     *
     * @throws BusinessException 非管理员调用时抛出
     */
    PageResult<CourseScheduleVO> pageQuery(Integer pageNum, Integer pageSize,
                                           String studentName, String teacherName,
                                           Integer weekDay, Integer status) {
        staffAccess.requireAdmin();
        List<Long> studentIds = queryUserIdsByName(studentName, "STUDENT");
        if (studentIds != null && studentIds.isEmpty()) {
            return views.emptyPageResult();
        }

        List<Long> teacherIds = queryUserIdsByName(teacherName, "TEACHER");
        if (teacherIds != null && teacherIds.isEmpty()) {
            return views.emptyPageResult();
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

    /**
     * 课程详情：同时校验租户隔离与教师可见范围。
     *
     * @throws BusinessException 排课不存在或越权时抛出
     */
    CourseScheduleVO getDetail(Long id) {
        Long teacherScope = teacherScheduleScope();
        CourseSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null || staffAccess.readTenant() != null && !staffAccess.readTenant().equals(schedule.getTenantId())
                || teacherScope != null && !teacherScope.equals(schedule.getTeacherId())) {
            throw new BusinessException("排课不存在或不在查看范围");
        }
        return views.buildDetailVO(schedule);
    }

    /** 课程名单：返回班级/单学生成员及是否请假，供计划页展示。 */
    List<PlanStudent> planStudents(Long id) {
        Long teacher = teacherScheduleScope();
        CourseSchedule schedule = getScheduleOrThrow(id);
        Long tenant = staffAccess.readTenant();
        if ((tenant != null && !tenant.equals(schedule.getTenantId()))
                || (teacher != null && !teacher.equals(schedule.getTeacherId()))) {
            throw new BusinessException("排课不存在或不在查看范围");
        }
        Map<Long, String> roster = planRosters(List.of(schedule)).getOrDefault(id, Map.of());
        Set<Long> onLeave = new java.util.HashSet<>(
                CourseScheduleAssembler.leaveStudentIds(schedule));
        return roster.entrySet().stream().map(student -> new PlanStudent(student.getKey().toString(),
                student.getValue(), true, onLeave.contains(student.getKey()))).toList();
    }

    /**
     * 批量组装排课的参与学生名单，避免逐行查询。
     *
     * <p>已签到/已完成（状态 1、4）以实际上课记录为准，并补上请假学生；
     * 其它状态按班级成员加单学生快照。学生姓名优先取记录里的快照，
     * 兜底取用户表姓名，最后兜底「姓名未找到」。</p>
     */
    Map<Long, Map<Long, String>> planRosters(List<CourseSchedule> plans) {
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

    /** 可选任课教师（含所属机构名称），管理员专用。 */
    List<PlanTeacherOption> planTeacherOptions() {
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

    /** 指定课次可选的本机构教师，用于调课下拉，管理员专用。 */
    List<TeacherOption> planTeachers(Long id) {
        staffAccess.requireAdmin();
        CourseSchedule schedule = getScheduleOrThrow(id);
        Long tenant = staffAccess.targetTenant(schedule.getTenantId());
        return db.query("""
                SELECT id, user_name FROM t_user
                WHERE tenant_id = ? AND role = 'TEACHER' AND status = 1 AND deleted = 0
                ORDER BY user_name, id
                """, (rs, row) -> new TeacherOption(rs.getString("id"), rs.getString("user_name")), tenant);
    }

    /**
     * 当前账号的教师可见范围：管理员返回 null（不限制），教师返回自身 ID。
     *
     * @throws BusinessException 非教师身份却走教师课表入口时抛出
     */
    Long teacherScheduleScope() {
        if (staffAccess.isAdmin()) return null;
        Long user = getCurrentUserId();
        if (!"TEACHER".equals(TenantContext.getTenantName()) || user == null) {
            throw new BusinessException("请通过我的课表查看个人课程");
        }
        return user;
    }

    /** 当前登录用户 ID，未认证时返回 null。 */
    static Long getCurrentUserId() {
        org.springframework.security.core.Authentication authentication =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Long id ? id : null;
    }

    /**
     * 按姓名模糊匹配用户 ID。
     *
     * @return 姓名为空时返回 null（表示不筛选），查无结果时返回空列表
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
     * 解析日期字符串，非法时返回 null 并告警（由调用方决定是否报错）。
     */
    static LocalDate parseDate(String date) {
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

    /** 取课程计划，不存在直接抛业务异常。 */
    CourseSchedule getScheduleOrThrow(Long id) {
        CourseSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null) {
            throw new BusinessException("课程计划不存在");
        }
        return schedule;
    }
}
