package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * 排课的实体装配层：把 DTO 落到实体、把排课落成上课记录，以及相关字段解析。
 *
 * <p>从 {@link CourseScheduleServiceImpl} 拆出。本类不开启事务、不写库，
 * 只做对象组装与字段校验，便于在写入链路中复用。</p>
 */
@Component
@RequiredArgsConstructor
class CourseScheduleAssembler {

    /** 上课记录默认状态：正常。 */
    private static final int RECORD_STATUS_NORMAL = 1;

    private final StaffAccess staffAccess;
    private final UserMapper userMapper;

    /**
     * 由 DTO 构建新排课实体。
     *
     * <p>平台管理员建课时，机构按任课教师所属机构推导；非平台管理员直接用当前上下文机构。</p>
     */
    CourseSchedule buildEntity(CourseScheduleDTO dto) {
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
        schedule.setStartDate(StringUtils.hasText(dto.getStartDate()) ? java.time.LocalDate.parse(dto.getStartDate()) : null);
        schedule.setEndDate(StringUtils.hasText(dto.getEndDate()) ? java.time.LocalDate.parse(dto.getEndDate()) : null);
        schedule.setStatus(dto.getStatus() != null ? dto.getStatus() : 0);
        schedule.setTenantId(staffAccess.targetTenant(TenantContext.isPlatformAdmin()
                ? staffAccess.account(dto.getTeacherId(), "TEACHER").getTenantId() : null));
        return schedule;
    }

    /**
     * 普通编辑：只覆盖 DTO 中显式传入的字段，未传字段保持原值。
     *
     * <p>注意这里不校验状态与冲突，调用方在装配完成后统一走
     * {@code validateParticipants} 与 {@code conflicts.check}。</p>
     */
    void updateBasicInfo(CourseSchedule schedule, CourseScheduleDTO dto) {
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
        if (StringUtils.hasText(dto.getStartDate())) schedule.setStartDate(CourseScheduleQueries.parseDate(dto.getStartDate()));
        if (StringUtils.hasText(dto.getEndDate())) schedule.setEndDate(CourseScheduleQueries.parseDate(dto.getEndDate()));
    }

    /**
     * 构建一条上课记录。
     *
     * @param studentId 学生 ID，null 表示整班占位记录（改名册时使用）
     */
    ClassRecord buildClassRecord(CourseSchedule schedule, Long studentId) {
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

        // 学生姓名取用户表快照，缺失时留空由前端兜底展示
        User student = studentId == null ? null : userMapper.selectById(studentId);
        record.setStudentName(student != null ? student.getUserName() : null);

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
     * 解析请假学生 ID 集合，非法值直接忽略（历史数据可能存在脏 ID）。
     */
    static Set<Long> leaveStudentIds(CourseSchedule schedule) {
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
     * 只有待上课与已签到状态允许登记请假。
     *
     * @throws BusinessException 其它状态抛出
     */
    static void validateStatusForLeave(CourseSchedule schedule) {
        if (schedule.getStatus() != 0 && schedule.getStatus() != 1) {
            throw new BusinessException("当前课程状态无法请假");
        }
    }
}
