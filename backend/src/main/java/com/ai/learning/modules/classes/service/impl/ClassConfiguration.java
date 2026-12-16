package com.ai.learning.modules.classes.service.impl;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.modules.classes.entity.ClassUser;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.mapper.ClassMapper;
import com.ai.learning.modules.classes.mapper.ClassUserMapper;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 班级配置保存：费用校验、成员同步与排课模板写入。 */
@Component
@RequiredArgsConstructor
class ClassConfiguration {

    private final ClassMapper classMapper;
    private final ClassUserMapper classUserMapper;
    private final UserMapper userMapper;
    private final CourseScheduleMapper courseScheduleMapper;

    /**
     * 保存班级的教师费用、成员与排课模板，是班级配置落库的唯一入口。
     *
     * <p>副作用按顺序发生：校验费用格式 → 同步班主任/任课教师成员关系 →
     * 校验并同步学生（不超过名额上限）→ 回写班主任与任课教师字段 →
     * 重建未指定具体日期的排课模板。</p>
     *
     * <p>成员同步为「差量」语义：未出现在提交名单中的成员置为失效并记录离班时间，
     * 不会物理删除，以保证历史上课记录仍可追溯；请求中为 null 的名单表示不改动该角色。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 费用非法、学生超出名额、
     *         成员不属于当前机构或账号已禁用、排课日期区间非法或缺少任课教师
     */
    void saveClassConfiguration(StudentClass entity, ClassCreateDTO dto) {
        Long classId = entity.getId();
        Long tenantId = entity.getTenantId();
        checkFee(dto.getHeadTeacherClassFee());
        checkFee(dto.getAssistantTeacherHourlyRate());
        if (dto.getHeadTeacherClassFee() != null) entity.setClassFee(dto.getHeadTeacherClassFee());
        if (dto.getAssistantTeacherHourlyRate() != null) entity.setHourlyRate(dto.getAssistantTeacherHourlyRate());

        List<ClassUser> active = classUserMapper.selectList(new LambdaQueryWrapper<ClassUser>()
                .eq(ClassUser::getClassId, classId).eq(ClassUser::getTenantId, tenantId)
                .eq(ClassUser::getStatus, 1));
        Set<Long> head = selectedTeacher(dto.getHeadTeacherId());
        Set<Long> instructor = selectedTeacher(dto.getAssistantTeacherId());
        syncMembers(entity, active, "HEAD_TEACHER", "TEACHER", head);
        syncMembers(entity, active, "ASSISTANT_TEACHER", "TEACHER", instructor);
        Set<Long> students = dto.getStudentIds() == null ? null : parseIds(dto.getStudentIds());
        int studentCount = students == null ? (int) active.stream().filter(m -> "STUDENT".equals(m.getRoleType()))
                .map(ClassUser::getUserId).distinct().count() : students.size();
        if (entity.getMaxStudentCount() != null && entity.getMaxStudentCount() > 0
                && studentCount > entity.getMaxStudentCount()) {
            throw new BusinessException("所选学生人数超过班级上限");
        }
        syncMembers(entity, active, "STUDENT", "STUDENT", students);
        entity.setCurrentStudentCount(studentCount);
        Long teacherId = instructor == null ? active.stream()
                .filter(m -> "ASSISTANT_TEACHER".equals(m.getRoleType())).map(ClassUser::getUserId)
                .findFirst().orElse(entity.getAssistantTeacherCode()) : instructor.stream().findFirst().orElse(null);
        Long headId = head == null ? entity.getHeadTeacherCode() : head.stream().findFirst().orElse(null);
        Long instructorCode = instructor == null ? entity.getAssistantTeacherCode() : teacherId;
        entity.setHeadTeacherCode(null);
        entity.setAssistantTeacherCode(null);
        classMapper.update(entity, new LambdaUpdateWrapper<StudentClass>()
                .eq(StudentClass::getId, classId).eq(StudentClass::getTenantId, tenantId)
                .set(StudentClass::getHeadTeacherCode, headId)
                .set(StudentClass::getAssistantTeacherCode, instructorCode));

        if (dto.getWeekDays() != null) {
            if (!dto.getWeekDays().isEmpty() && (entity.getStartDate() == null || entity.getEndDate() == null
                    || entity.getEndDate().isBefore(entity.getStartDate())
                    || entity.getEndDate().isAfter(entity.getStartDate().plusYears(1)))) {
                throw new BusinessException("请设置有效的课程起止日期，排课范围最长一年");
            }
            if (teacherId == null && !dto.getWeekDays().isEmpty()) {
                throw new BusinessException("请先选择排课的任课教师");
            }
            courseScheduleMapper.delete(new LambdaQueryWrapper<CourseSchedule>()
                    .eq(CourseSchedule::getClassId, classId).isNull(CourseSchedule::getPlanDate));
            for (ClassCreateDTO.WeekDayTime slot : dto.getWeekDays()) {
                courseScheduleMapper.insert(buildSchedule(entity, teacherId, slot, tenantId));
            }
        } else if (instructor != null || dto.getAssistantTeacherHourlyRate() != null) {
            if (instructor != null && teacherId == null && courseScheduleMapper.selectCount(
                    new LambdaQueryWrapper<CourseSchedule>().eq(CourseSchedule::getClassId, classId)
                            .isNull(CourseSchedule::getPlanDate)) > 0) {
                throw new BusinessException("班级已有排课模板，请先指定接任教师");
            }
            if (teacherId == null && dto.getAssistantTeacherHourlyRate() == null) return;
            courseScheduleMapper.update(null, new LambdaUpdateWrapper<CourseSchedule>()
                    .eq(CourseSchedule::getClassId, classId).isNull(CourseSchedule::getPlanDate)
                    .set(teacherId != null, CourseSchedule::getTeacherId, teacherId)
                    .set(dto.getAssistantTeacherHourlyRate() != null, CourseSchedule::getHourlyRate, entity.getHourlyRate()));
        }
    }

    private void syncMembers(StudentClass entity, List<ClassUser> active, String role, String userType, Set<Long> selected) {
        if (selected == null) return;
        Long tenant = entity.getTenantId();
        List<User> users = selected.isEmpty() ? List.of() : userMapper.selectList(new LambdaQueryWrapper<User>()
                .select(User::getId, User::getStatus)
                .in(User::getId, selected).eq(User::getTenantId, tenant).eq(User::getRole, userType));
        if (users.size() != selected.size()) {
            throw new BusinessException("所选教师或学生不属于当前机构，或账号已删除");
        }
        Set<Long> retained = new HashSet<>();
        for (ClassUser member : active) {
            if (!role.equals(member.getRoleType())) continue;
            if (selected.contains(member.getUserId()) && retained.add(member.getUserId())) continue;
            member.setStatus(0);
            member.setLeaveTime(LocalDateTime.now());
            classUserMapper.updateById(member);
        }
        for (User user : users) {
            if (retained.contains(user.getId())) continue;
            if (!Byte.valueOf((byte) 1).equals(user.getStatus())) {
                throw new BusinessException("不能新加入已禁用的教师或学生");
            }
            addClassUser(entity.getId(), user.getId(), userType, role, tenant);
        }
    }

    private Set<Long> selectedTeacher(String teacherId) {
        return teacherId == null ? null : parseIds(isNotEmpty(teacherId) ? List.of(teacherId) : List.of());
    }

    static Set<Long> parseIds(List<String> rawIds) {
        Set<Long> ids = new LinkedHashSet<>();
        try {
            for (String id : rawIds) ids.add(Long.valueOf(id));
        } catch (NumberFormatException e) {
            throw new BusinessException("教师或学生 ID 无效");
        }
        return ids;
    }

    static boolean isNotEmpty(String str) {
        return str != null && !str.isEmpty();
    }

    private void checkFee(BigDecimal fee) {
        if (fee != null && (fee.signum() < 0 || fee.stripTrailingZeros().scale() > 2
                || fee.compareTo(new BigDecimal("99999999.99")) > 0)) {
            throw new BusinessException("费用须为非负金额，最多保留两位小数");
        }
    }

    private void addClassUser(Long classId, Long userId, String userType, String roleType, Long tenantId) {
        ClassUser cu = new ClassUser();
        cu.setClassId(classId);
        cu.setUserId(userId);
        cu.setUserType(userType);
        cu.setRoleType(roleType);
        cu.setStatus(1);
        cu.setJoinTime(LocalDateTime.now());
        cu.setTenantId(tenantId);
        classUserMapper.insert(cu);
    }

    private CourseSchedule buildSchedule(StudentClass entity, Long teacherId, ClassCreateDTO.WeekDayTime wdt, Long tenantId) {
        CourseSchedule schedule = new CourseSchedule();
        schedule.setClassId(entity.getId());
        schedule.setStudentId(0L);
        schedule.setTeacherId(teacherId);
        schedule.setCourseName(entity.getClassName());
        schedule.setCourseType("班级课程");
        schedule.setWeekDay(wdt.getWeekDay());
        schedule.setStartTime(wdt.getStartTime());
        schedule.setEndTime(wdt.getEndTime());
        schedule.setHourlyRate(entity.getHourlyRate());
        schedule.setClassroom(entity.getClassroom());
        schedule.setStartDate(entity.getStartDate());
        schedule.setEndDate(entity.getEndDate());
        schedule.setStatus(1);
        schedule.setTenantId(tenantId);
        return schedule;
    }
}
