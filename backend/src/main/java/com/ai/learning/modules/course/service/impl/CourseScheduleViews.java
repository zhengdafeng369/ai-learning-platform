package com.ai.learning.modules.course.service.impl;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.mapper.ClassMapper;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.vo.CourseScheduleVO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 组装通过权限校验的排课列表、课程计划和详情。分页查询后批量补齐关联名称，
 * 避免每行重复查库，并让写入服务专注于事务及课程状态变更。
 */
@Component
@RequiredArgsConstructor
class CourseScheduleViews {
    private final UserMapper userMapper;
    private final ClassMapper classMapper;

    /** 空分页结果，供查询层在筛选无命中时直接返回，避免重复构造。 */
    PageResult<CourseScheduleVO> emptyPageResult() {
        PageResult<CourseScheduleVO> result = new PageResult<>();
        result.setRecords(Collections.emptyList());
        result.setTotal(0L);
        return result;
    }

    /**
     * 构建课程计划分页结果（计划页面专用）
     */
    PageResult<CourseScheduleVO> buildPlanPageResult(Page<CourseSchedule> page, Map<Long, Map<Long, String>> rosters) {
        List<CourseSchedule> records = page.getRecords();

        // 批量查询关联数据
        NameMappings mappings = buildNameMappings(records);

        List<CourseScheduleVO> voList = records.stream()
                .map(s -> {
                    CourseScheduleVO vo = convertToPlanVO(s, mappings);
                    vo.setStudentNames(List.copyOf(rosters.getOrDefault(s.getId(), Map.of()).values()));
                    return vo;
                })
                .collect(Collectors.toList());

        PageResult<CourseScheduleVO> result = new PageResult<>();
        result.setRecords(voList);
        result.setTotal(page.getTotal());
        return result;
    }

    /**
     * 构建课程计划分页结果（排课管理专用）
     */
    PageResult<CourseScheduleVO> buildPageResult(Page<CourseSchedule> page) {
        List<CourseSchedule> records = page.getRecords();
        if (records.isEmpty()) {
            return emptyPageResult();
        }

        NameMappings mappings = buildNameMappings(records);

        List<CourseScheduleVO> voList = records.stream()
                .map(s -> convertToVO(s, mappings))
                .collect(Collectors.toList());

        PageResult<CourseScheduleVO> result = new PageResult<>();
        result.setRecords(voList);
        result.setTotal(page.getTotal());
        return result;
    }

    /**
     * 构建详细VO
     */
    CourseScheduleVO buildDetailVO(CourseSchedule schedule) {
        CourseScheduleVO vo = new CourseScheduleVO();
        vo.setId(schedule.getId());
        vo.setStudentId(schedule.getStudentId());
        vo.setTeacherId(schedule.getTeacherId());
        vo.setClassId(schedule.getClassId());

        // 查询关联名称
        User student = userMapper.selectById(schedule.getStudentId());
        vo.setStudentName(student != null ? student.getUserName() : "");

        User teacher = userMapper.selectById(schedule.getTeacherId());
        vo.setTeacherName(teacher != null ? teacher.getUserName() : "");

        if (schedule.getClassId() != null) {
            StudentClass cls = classMapper.selectById(schedule.getClassId());
            vo.setClassName(cls != null ? cls.getClassName() : "");
        }

        vo.setCourseName(schedule.getCourseName());
        vo.setCourseType(schedule.getCourseType());
        vo.setWeekDay(schedule.getWeekDay());
        vo.setStartTime(schedule.getStartTime());
        vo.setEndTime(schedule.getEndTime());
        vo.setHourlyRate(schedule.getHourlyRate());
        vo.setClassroom(schedule.getClassroom());
        vo.setPlanDate(schedule.getPlanDate());
        vo.setStartDate(schedule.getStartDate() != null ? schedule.getStartDate().toString() : null);
        vo.setEndDate(schedule.getEndDate() != null ? schedule.getEndDate().toString() : null);
        vo.setStatus(schedule.getStatus());
        vo.setCreateTime(schedule.getCreateTime());

        // 操作相关字段
        vo.setLeaveStudentIds(schedule.getLeaveStudentIds());
        vo.setLatestLeaveStudentIds(schedule.getLatestLeaveStudentIds());
        applyPlanHighlights(schedule, vo);
        vo.setOperateReason(schedule.getOperateReason());
        vo.setOperateType(schedule.getOperateType());
        vo.setOperateTime(schedule.getOperateTime());
        vo.setOperateBy(schedule.getOperateBy());

        return vo;
    }

    /**
     * 转换为计划页面VO（包含操作字段）
     */
    private CourseScheduleVO convertToPlanVO(CourseSchedule schedule, NameMappings mappings) {
        CourseScheduleVO vo = new CourseScheduleVO();
        vo.setId(schedule.getId());
        vo.setClassId(schedule.getClassId());
        vo.setClassName(schedule.getClassId() == null ? "" : mappings.classMap.getOrDefault(schedule.getClassId(), ""));
        vo.setStudentId(schedule.getStudentId());
        vo.setStudentName(schedule.getStudentId() == null ? "" : mappings.studentMap.getOrDefault(schedule.getStudentId(), ""));
        vo.setTeacherId(schedule.getTeacherId());
        vo.setTeacherName(mappings.teacherMap.getOrDefault(schedule.getTeacherId(), ""));
        vo.setCourseName(schedule.getCourseName());
        vo.setCourseType(schedule.getCourseType());
        vo.setWeekDay(schedule.getWeekDay());
        vo.setStartTime(schedule.getStartTime());
        vo.setEndTime(schedule.getEndTime());
        vo.setHourlyRate(schedule.getHourlyRate());
        vo.setClassroom(schedule.getClassroom());
        vo.setPlanDate(schedule.getPlanDate());
        vo.setStatus(schedule.getStatus());
        vo.setCreateTime(schedule.getCreateTime());

        // 操作相关字段（计划页面需要展示）
        vo.setLeaveStudentIds(schedule.getLeaveStudentIds());
        vo.setLatestLeaveStudentIds(schedule.getLatestLeaveStudentIds());
        applyPlanHighlights(schedule, vo);
        vo.setOperateReason(schedule.getOperateReason());
        vo.setOperateType(schedule.getOperateType());
        vo.setOperateTime(schedule.getOperateTime());
        vo.setOperateBy(schedule.getOperateBy());

        return vo;
    }

    private void applyPlanHighlights(CourseSchedule schedule, CourseScheduleVO vo) {
        vo.setLegacyAdjustment(Boolean.TRUE.equals(schedule.getLegacyAdjustment()));
        if (schedule.getOriginalStartTime() == null) return;
        vo.setTimeChanged(!Objects.equals(schedule.getOriginalPlanDate(), schedule.getPlanDate())
                || !samePlanTime(schedule.getOriginalStartTime(), schedule.getStartTime())
                || !samePlanTime(schedule.getOriginalEndTime(), schedule.getEndTime()));
        vo.setTeacherChanged(!Objects.equals(schedule.getOriginalTeacherId(), schedule.getTeacherId()));
    }

    private boolean samePlanTime(String original, String current) {
        if (Objects.equals(original, current)) return true;
        if (original == null || current == null) return false;
        try {
            return java.time.LocalTime.parse(original).equals(java.time.LocalTime.parse(current));
        } catch (java.time.format.DateTimeParseException e) {
            return false;
        }
    }

    /**
     * 转换为排课管理VO
     */
    private CourseScheduleVO convertToVO(CourseSchedule schedule, NameMappings mappings) {
        CourseScheduleVO vo = new CourseScheduleVO();
        vo.setId(schedule.getId());
        vo.setStudentId(schedule.getStudentId());
        vo.setStudentName(schedule.getStudentId() == null ? "" : mappings.studentMap.getOrDefault(schedule.getStudentId(), ""));
        vo.setTeacherId(schedule.getTeacherId());
        vo.setTeacherName(mappings.teacherMap.getOrDefault(schedule.getTeacherId(), ""));
        vo.setClassId(schedule.getClassId());
        vo.setClassName(schedule.getClassId() == null ? "" : mappings.classMap.getOrDefault(schedule.getClassId(), ""));
        vo.setCourseName(schedule.getCourseName());
        vo.setCourseType(schedule.getCourseType());
        vo.setWeekDay(schedule.getWeekDay());
        vo.setStartTime(schedule.getStartTime());
        vo.setEndTime(schedule.getEndTime());
        vo.setHourlyRate(schedule.getHourlyRate());
        vo.setClassroom(schedule.getClassroom());
        vo.setStartDate(schedule.getStartDate() != null ? schedule.getStartDate().toString() : null);
        vo.setEndDate(schedule.getEndDate() != null ? schedule.getEndDate().toString() : null);
        vo.setStatus(schedule.getStatus());
        vo.setCreateTime(schedule.getCreateTime());
        return vo;
    }

    /**
     * 构建关联数据映射
     */
    private NameMappings buildNameMappings(List<CourseSchedule> schedules) {
        Set<Long> studentIds = schedules.stream()
                .map(CourseSchedule::getStudentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Set<Long> teacherIds = schedules.stream()
                .map(CourseSchedule::getTeacherId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Set<Long> classIds = schedules.stream()
                .map(CourseSchedule::getClassId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, String> studentMap = queryUserMap(studentIds);
        Map<Long, String> teacherMap = queryUserMap(teacherIds);
        Map<Long, String> classMap = queryClassMap(classIds);

        return new NameMappings(studentMap, teacherMap, classMap);
    }

    /**
     * 批量查询用户名称
     */
    private Map<Long, String> queryUserMap(Set<Long> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUserName));
    }

    /**
     * 批量查询班级名称
     */
    private Map<Long, String> queryClassMap(Set<Long> classIds) {
        if (classIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return classMapper.selectBatchIds(classIds).stream()
                .collect(Collectors.toMap(StudentClass::getId, StudentClass::getClassName));
    }

    private record NameMappings(
            Map<Long, String> studentMap,
            Map<Long, String> teacherMap,
            Map<Long, String> classMap
    ) {}
}