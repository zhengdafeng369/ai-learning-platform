package com.ai.learning.modules.classes.service.impl;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 按排课模板生成班级课程计划。调用方负责获取班级行锁。 */
@Slf4j
@Component
@RequiredArgsConstructor
class ClassScheduling {

    private final CourseScheduleMapper courseScheduleMapper;
    private final ScheduleConflicts conflicts;

    /**
     * 按排课模板展开成具体日期的课次。
     *
     * <p>模板指 {@code plan_date} 为空的排课行，按星期匹配后从「班级开始日与今天较晚者」
     * 逐天推进到结束日；同一「日期 + 起止时间」已存在课次时跳过，因此可重复调用做补齐。</p>
     *
     * <p>副作用：会向 t_course_schedule 插入新记录，状态为 0（待上课）。
     * 本方法不开启事务，也不加锁，调用方需先持有班级行锁，否则并发生成可能重复插入。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 班级缺起止日期、无排课模板或存在排课冲突
     */
    void generate(StudentClass cls) {
        Long classId = cls.getId();
        Set<String> existing = courseScheduleMapper.selectList(new LambdaQueryWrapper<CourseSchedule>()
                .eq(CourseSchedule::getClassId, classId).isNotNull(CourseSchedule::getPlanDate)).stream()
                .map(s -> s.getPlanDate() + "|" + s.getStartTime() + "|" + s.getEndTime())
                .collect(Collectors.toSet());

        if (cls.getStartDate() == null || cls.getEndDate() == null)
            throw new BusinessException("请先设置开始和结束日期");

        // 查询排课模板
        List<CourseSchedule> templates = courseScheduleMapper.selectList(
                new LambdaQueryWrapper<CourseSchedule>()
                        .eq(CourseSchedule::getClassId, classId)
                        .isNull(CourseSchedule::getPlanDate)); // 模板没有planDate

        if (templates.isEmpty()) throw new BusinessException("无排课模板");
        conflicts.checkClass(classId, cls.getTenantId());

        LocalDate current = cls.getStartDate().isBefore(LocalDate.now()) ? LocalDate.now() : cls.getStartDate();
        LocalDate end = cls.getEndDate();
        Long tenantId = cls.getTenantId();
        int count = 0;

        while (!current.isAfter(end)) {
            int weekDay = current.getDayOfWeek().getValue();
            for (CourseSchedule t : templates) {
                if (t.getWeekDay() != null && t.getWeekDay() == weekDay
                        && existing.add(current + "|" + t.getStartTime() + "|" + t.getEndTime())) {
                    CourseSchedule plan = new CourseSchedule();
                    plan.setClassId(classId);
                    plan.setTeacherId(t.getTeacherId());
                    plan.setCourseName(cls.getClassName());
                    plan.setCourseType("班级课程");
                    plan.setWeekDay(weekDay);
                    plan.setStartTime(t.getStartTime());
                    plan.setEndTime(t.getEndTime());
                    plan.setHourlyRate(cls.getHourlyRate());
                    plan.setClassroom(cls.getClassroom());
                    plan.setPlanDate(current);
                    plan.setStatus(0);
                    plan.setTenantId(tenantId);
                    courseScheduleMapper.insert(plan);
                    count++;
                }
            }
            current = current.plusDays(1);
        }
        log.info("[生成计划] 班级ID={}, 新生成{}条计划", classId, count);
    }
}
